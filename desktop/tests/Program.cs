using FluxShell.Desktop;
using FluxShell.Desktop.Services;
using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;

internal partial class Program {
    [DllImport("kernel32")] static extern bool SetConsoleOutputCP(uint cp);
    [DllImport("kernel32")] static extern bool SetConsoleCP(uint cp);
    static int Main(string[] args){
        if(args.Contains("sleeper")){Thread.Sleep(180000);return 0;}
        if(args.Length>0&&args[0]=="pair-responder"){try{RunPairResponder(args).GetAwaiter().GetResult();return 0;}catch(Exception e){Console.Error.WriteLine("ERROR "+e.Message);return 1;}}
        if(args.Length>0&&args[0]=="pair-initiator"){try{RunPairInitiator(args).GetAwaiter().GetResult();return 0;}catch(Exception e){Console.Error.WriteLine("ERROR "+e.Message);return 1;}}
        if(args.Contains("child")){
            SetConsoleOutputCP(65001);SetConsoleCP(65001);Console.InputEncoding=new UTF8Encoding(false);Console.OutputEncoding=new UTF8Encoding(false);
            Console.CancelKeyPress+=(_,e)=>{e.Cancel=true;Console.WriteLine("CANCEL_OK");};
            Console.WriteLine("READY");string? line;
            while(true){line=Console.ReadLine();if(line==null)continue;if(line=="spawn"){
                var si=new ProcessStartInfo(Environment.ProcessPath!){UseShellExecute=false,CreateNoWindow=true};
                si.ArgumentList.Add(typeof(Program).Assembly.Location);si.ArgumentList.Add("sleeper");using var sub=Process.Start(si)!;
                Console.WriteLine($"DESC={sub.Id};");continue;}if(line=="exit")break;Console.WriteLine("ACK["+line+"]");Console.WriteLine($"SIZE={Console.WindowWidth}x{Console.WindowHeight}");}return 0;
        }
        if(args.Contains("--auth-restart")){
            try{RunAuthRestart().GetAwaiter().GetResult();return 0;}catch(Exception e){Console.Error.WriteLine(e);return 1;}
        }
        string? logPath=args.FirstOrDefault(a=>!a.StartsWith("--"));
        if(logPath!=null){var log=new StreamWriter(logPath){AutoFlush=true};Console.SetOut(log);Console.SetError(log);}
        try{Run(args.Contains("--fast")).GetAwaiter().GetResult();return 0;}catch(Exception e){Console.Error.WriteLine(e);return 1;}
    }

    static async Task ProbeAiAsync(){
        var state=new DesktopState();string known=Path.Combine(Path.GetTempPath(),"flux-ai-none-knownhosts");
        foreach(string prov in new[]{"opencode","codex"}){
            Console.WriteLine("AI_PROBE "+prov+" start");
            await using AiClient client=prov=="opencode"?(AiClient)new OpenCodeClient(false,null,state,known,""):new CodexClient(false,null,state,known,"");
            client.EventReceived+=ev=>Console.WriteLine("EVENT "+ev.Kind+" "+(ev.Text.Length>120?ev.Text[..120]:ev.Text));
            client.ApprovalHandler=req=>{Console.WriteLine("APPROVAL "+req.Title);return Task.FromResult(false);};
            using var cts=new CancellationTokenSource(25000);
            try{
                await client.ConnectAsync("/tmp/fluxshell-ai-lab",false,null,cts.Token);
                Console.WriteLine("AI_PROBE "+prov+" connected session="+client.SessionId);
                var result=await client.RunTurnAsync("Reply with only the word pong",cts.Token);
                Console.WriteLine("AI_PROBE "+prov+" result outcome="+result.Outcome+" in="+result.InputTokens+" out="+result.OutputTokens);
            }catch(Exception e){Console.WriteLine("AI_PROBE "+prov+" ERROR "+e.GetType().Name+" "+e.Message);}
        }
    }

    static void Check(bool ok,string name){if(!ok)throw new Exception("FAIL "+name);Console.WriteLine("PASS "+name);}
    sealed class Probe : IDisposable {
        internal readonly ConPty Pty;
        readonly StringBuilder output=new();
        internal readonly ManualResetEventSlim End=new();
        internal Probe(string? exe=null,string? args=null){Pty=new ConPty(exe??Environment.ProcessPath!, args??(((char)34)+typeof(Program).Assembly.Location+((char)34)+" child"),80,24);
            Pty.Run(s=>{lock(output)output.Append(s);},()=>End.Set());}
        internal bool Has(string s){lock(output)return output.ToString().Contains(s);}
        internal void Expect(string s)=>Check(SpinWait.SpinUntil(()=>Has(s),8000),Has(s)?s:s+" stream="+output.ToString().Replace("\x1b","<ESC>"));
        internal int Descendant(){Pty.Send("spawn\r");int pid=0;
            if(!SpinWait.SpinUntil(()=>{lock(output){var m=System.Text.RegularExpressions.Regex.Match(output.ToString(),@"DESC=(\d+);");return m.Success&&int.TryParse(m.Groups[1].Value,out pid);}},8000))throw new Exception("Missing descendant PID");
            return pid;}
        public void Dispose()=>Pty.Dispose();
    }
    static int FreeTcpPort(){var l=new TcpListener(IPAddress.Loopback,0);l.Start();int p=((IPEndPoint)l.LocalEndpoint).Port;l.Stop();return p;}
    static int FreeUdpPort(){using var u=new UdpClient(new IPEndPoint(IPAddress.Loopback,0));return ((IPEndPoint)u.Client.LocalEndPoint!).Port;}


    sealed class AuthConfig {
        public string AskPassExe { get; set; } = "";
        public string StateDir { get; set; } = "";
        public string TargetHost { get; set; } = "127.0.0.1";
        public int TargetPort { get; set; }
        public string TargetUser { get; set; } = "bars";
        public string TargetProtectedKey { get; set; } = "";
        public string TargetProtectedPassphrase { get; set; } = "";
        public string TargetPlainKey { get; set; } = "";
        public int JumpKeyPort { get; set; }
        public string JumpKeyUser { get; set; } = "bars";
        public string JumpKeyKey { get; set; } = "";
        public string JumpKeyPassphrase { get; set; } = "";
        public int JumpPwPort { get; set; }
        public string JumpPwUser { get; set; } = "fluxjump";
        public string JumpPwPassword { get; set; } = "";
        public int PasswordPort { get; set; }
        public string PasswordUser { get; set; } = "fluxpw";
        public string PasswordSecret { get; set; } = "";
        public bool AgentEnabled { get; set; }
    }
    static AuthConfig LoadAuthConfig(){
        string path=Environment.GetEnvironmentVariable("FLUX_TEST_AUTH_CONFIG")??throw new Exception("FLUX_TEST_AUTH_CONFIG missing");
        var cfg=JsonSerializer.Deserialize<AuthConfig>(File.ReadAllText(path),new JsonSerializerOptions{PropertyNameCaseInsensitive=true})??throw new Exception("invalid auth config");
        if(!string.IsNullOrWhiteSpace(cfg.AskPassExe)) SshCredentialResolver.AskPassExecutableOverride=cfg.AskPassExe;
        return cfg;
    }
    static string Sha256File(string path)=>Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(File.ReadAllBytes(path)));
    static async Task RunAuthRestart(){
        var cfg=LoadAuthConfig();
        SessionSecretStore.Clear();
        string statePath=Path.Combine(cfg.StateDir,"desktop.json");
        Check(File.Exists(statePath),"restart: persisted desktop.json exists");
        var state=DesktopState.Load(statePath);
        await ExecuteAuthMatrix(state,statePath,cfg,true);
        Console.WriteLine("AUTH_RESTART_OK");
    }
    static async Task<(bool Ok,string Output)> RunTerminalProbe(SshLaunch launch,string marker){
        var tcs=new TaskCompletionSource<bool>();
        var sb=new StringBuilder();
        using var pty=new ConPty(SshCommand.SshExe,WindowsArguments.Encode(launch.Arguments),110,30,launch.Environment);
        pty.Run(s=>{lock(sb){sb.Append(s);if(sb.ToString().Contains(marker))tcs.TrySetResult(true);}},
            ()=>{lock(sb)tcs.TrySetResult(sb.ToString().Contains(marker));});
        var done=await Task.WhenAny(tcs.Task,Task.Delay(30000));
        bool ok=done==tcs.Task&&await tcs.Task;
        string output;lock(sb)output=sb.ToString();
        return (ok,output);
    }
    static async Task<string> RunFluxAiSshCommand(Profile profile,DesktopState state,string knownHosts,string marker){
        var psi=AiProcess.RemoteSshStartInfo(profile,state,knownHosts,$"echo {marker}");
        string? cfg=SshCommand.ConfigPathFromEnvironment(psi.Environment);
        try{
            using var proc=Process.Start(psi)??throw new IOException("Cannot start Flux AI SSH process");
            var outTask=proc.StandardOutput.ReadToEndAsync();var errTask=proc.StandardError.ReadToEndAsync();
            using var cts=new CancellationTokenSource(30000);
            await proc.WaitForExitAsync(cts.Token);
            string output=await outTask+"\n"+await errTask;
            return proc.ExitCode==0?output:"exit="+proc.ExitCode+" "+output;
        }finally{SshCommand.CleanupConfig(cfg);}
    }
    static async Task ExecuteAuthMatrix(DesktopState state,string statePath,AuthConfig cfg,bool restart){
        string phase=restart?"restart":"fresh";
        string stateDir=Path.GetDirectoryName(statePath)!;
        string knownHosts=SshKeyService.KnownHosts(stateDir);
        var targets=state.Profiles.Where(p=>p.Name.StartsWith("qa-",StringComparison.Ordinal)&&!p.Name.Contains("-bastion",StringComparison.Ordinal)).ToList();
        Check(targets.Count>=3,phase+": auth matrix profiles present");
        foreach(var profile in targets){
            string id=profile.Name.Replace("qa-","");
            string expectedPrefix=phase+" ["+id+"]";
            if(id is "plain" or "agent"){
                var launch=SshCommand.BuildLaunch(profile,state,false,remoteCommand:"true",knownHostsPath:knownHosts);
                Check(!launch.Environment.ContainsKey("SSH_ASKPASS"),expectedPrefix+": unprotected key / agent auth does not need askpass");
                launch.Cleanup();
            }else{
                var launch=SshCommand.BuildLaunch(profile,state,false,remoteCommand:"true",knownHostsPath:knownHosts);
                Check(launch.Environment.ContainsKey("SSH_ASKPASS")&&launch.Environment.ContainsKey("FLUXSHELL_ASKPASS_PAYLOAD"),expectedPrefix+": protected/password auth configures askpass");
                Check(!File.ReadAllText(launch.ConfigPath!).Contains("BatchMode yes"),expectedPrefix+": askpass connections are not blocked by BatchMode");
                launch.Cleanup();
            }
            string marker="FLUX_"+Guid.NewGuid().ToString("N")[..10];
            var res=await SshRunner.RunAsync(profile,state,$"echo {marker}",knownHosts,20000,65536);
            Check(res.ExitCode==0&&res.Output.Contains(marker),expectedPrefix+": SshRunner command auth ("+res.Error.Replace("\n"," ").Replace("\r"," ")+")");
            string aiMarker="FLUXAI_"+Guid.NewGuid().ToString("N")[..10];
            string aiOut=await RunFluxAiSshCommand(profile,state,knownHosts,aiMarker);
            Check(aiOut.Contains(aiMarker),expectedPrefix+": Flux AI remote SSH startup auth");
            string termMarker="FLUXTERM_"+Guid.NewGuid().ToString("N")[..10];
            var termLaunch=SshCommand.BuildLaunch(profile,state,true,remoteCommand:$"echo {termMarker}",knownHostsPath:knownHosts);
            if(id is "plain" or "agent") Check(!termLaunch.Environment.ContainsKey("SSH_ASKPASS"),expectedPrefix+": unprotected key / agent interactive terminal needs no askpass");
            else Check(termLaunch.Environment.ContainsKey("SSH_ASKPASS"),expectedPrefix+": interactive terminal uses askpass for trusted host");
            var termProbe=await RunTerminalProbe(termLaunch,termMarker);
            termLaunch.Cleanup();
            Check(termProbe.Ok,expectedPrefix+": ConPTY terminal SSH authentication"+(termProbe.Ok?"":" output="+termProbe.Output.Replace("\x1b","<ESC>").Replace("\r","").Replace("\n"," | ")));
            if(id!="password"){
                await using var sftp=await SftpClient.ConnectAsync(profile,state,knownHosts);
                var home=await sftp.ListAsync(sftp.Home);
                Check(sftp.Home.StartsWith('/')&&home is not null,expectedPrefix+": SFTP connect/list");
                if(id is "protected" or "jumpkey" or "jumppassword"){
                    string remoteDir=sftp.Home.TrimEnd('/')+"/.fluxauth-"+Guid.NewGuid().ToString("N")[..8];
                    string localUp=Path.Combine(Path.GetTempPath(),"fluxauth-"+Guid.NewGuid().ToString("N")[..8]+".txt");
                    string localDown=localUp+".down";
                    string text="FluxShell auth upload "+Guid.NewGuid().ToString("N");
                    await sftp.MakeDirectoryAsync(remoteDir);
                    try{
                        await File.WriteAllTextAsync(localUp,text);
                        await sftp.UploadAsync(localUp,remoteDir+"/file.txt",null);
                        await sftp.DownloadAsync(remoteDir+"/file.txt",localDown,null);
                        Check(await File.ReadAllTextAsync(localDown)==text,expectedPrefix+": SFTP upload/download round trip");
                        await sftp.RemoveAsync(remoteDir+"/file.txt");
                    }finally{
                        try{await sftp.RemoveDirectoryAsync(remoteDir);}catch{}
                        try{File.Delete(localUp);}catch{}
                        try{File.Delete(localDown);}catch{}
                    }
                }
            }
            if(id!="password"){
                var mon=new MonitorSession();
                var sample=await mon.SampleAsync(profile,state,knownHosts);
                Check(sample.Memory.TotalKb>0&&sample.Disks.Count>0&&sample.Processes.Count>0,expectedPrefix+": monitoring real /proc sample");
            }
        }
    }
    static async Task RunAuthSuite(){
        var cfg=LoadAuthConfig();
        Check(File.Exists(cfg.AskPassExe),"live auth: FluxShell askpass executable exists");
        string stateDir=cfg.StateDir;
        Directory.CreateDirectory(stateDir);
        foreach(string f in Directory.EnumerateFiles(stateDir)){try{File.Delete(f);}catch{}}
        string knownHosts=SshKeyService.KnownHosts(stateDir);
        string statePath=Path.Combine(stateDir,"desktop.json");
        SessionSecretStore.Clear();
        // Import the test private keys through the app key store; sources must not change.
        string srcProtectedHash=Sha256File(cfg.TargetProtectedKey),srcPlainHash=Sha256File(cfg.TargetPlainKey),srcJumpHash=Sha256File(cfg.JumpKeyKey);
        string keyDir=SshKeyService.KeysDirectory(stateDir);
        var protectedKey=await SshKeyService.ImportAsync(keyDir,cfg.TargetProtectedKey,"qa_target_protected");
        var plainKey=await SshKeyService.ImportAsync(keyDir,cfg.TargetPlainKey,"qa_target_plain");
        var jumpKey=await SshKeyService.ImportAsync(keyDir,cfg.JumpKeyKey,"qa_jump_protected");
        Check(protectedKey.Encrypted&&!plainKey.Encrypted&&jumpKey.Encrypted,"live auth: imported protected and unprotected OpenSSH keys");
        Check(Sha256File(cfg.TargetProtectedKey)==srcProtectedHash&&Sha256File(cfg.TargetPlainKey)==srcPlainHash&&Sha256File(cfg.JumpKeyKey)==srcJumpHash,"live auth: source test keys unchanged after import");
        async Task Trust(string host,int port,string label){
            var keys=await SshKeyService.ScanHostAsync(host,port,5);
            Check(keys.Count>0,"live auth: host key scan "+label);
            SshKeyService.TrustHostKeys(stateDir,keys);
        }
        await Trust(cfg.TargetHost,cfg.TargetPort,"target");
        if(cfg.JumpKeyPort>0) await Trust(cfg.TargetHost,cfg.JumpKeyPort,"jump-key");
        if(cfg.JumpPwPort>0) await Trust(cfg.TargetHost,cfg.JumpPwPort,"jump-password");
        if(cfg.PasswordPort>0) await Trust(cfg.TargetHost,cfg.PasswordPort,"password-target");
        long now=DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var state=new DesktopState{Russian=true};
        string host=cfg.TargetHost;
        var pPlain=new Profile(Guid.NewGuid(),"qa-plain",host,cfg.TargetUser,cfg.TargetPort,plainKey.Path){AuthMode="key",KeepAlive=15,ConnectTimeout=10,UpdatedAt=now};
        var pProtected=new Profile(Guid.NewGuid(),"qa-protected",host,cfg.TargetUser,cfg.TargetPort,protectedKey.Path){AuthMode="key",KeepAlive=15,ConnectTimeout=10,EncryptedPassphrase=SecretProtector.Protect(cfg.TargetProtectedPassphrase),UpdatedAt=now};
        state.Profiles.Add(pPlain);state.Profiles.Add(pProtected);
        var secrets=new List<string>{cfg.TargetProtectedPassphrase};
        Profile? jumpKeyProfile=null;
        if(cfg.JumpKeyPort>0){
            jumpKeyProfile=new Profile(Guid.NewGuid(),"qa-bastion-key",host,cfg.JumpKeyUser,cfg.JumpKeyPort,jumpKey.Path){AuthMode="key",KeepAlive=15,ConnectTimeout=10,EncryptedPassphrase=SecretProtector.Protect(cfg.JumpKeyPassphrase),UpdatedAt=now};
            var pJumpKey=new Profile(Guid.NewGuid(),"qa-jumpkey",host,cfg.TargetUser,cfg.TargetPort,protectedKey.Path){AuthMode="key",KeepAlive=15,ConnectTimeout=10,JumpProfileId=jumpKeyProfile.Id,EncryptedPassphrase=SecretProtector.Protect(cfg.TargetProtectedPassphrase),UpdatedAt=now};
            state.Profiles.Add(jumpKeyProfile);state.Profiles.Add(pJumpKey);
            secrets.Add(cfg.JumpKeyPassphrase);
        }
        if(cfg.AgentEnabled){
            var pAgent=new Profile(Guid.NewGuid(),"qa-agent",host,cfg.TargetUser,cfg.TargetPort,""){AuthMode="agent",KeepAlive=15,ConnectTimeout=10,UpdatedAt=now};
            state.Profiles.Add(pAgent);
            if(jumpKeyProfile is not null){
                var pAgentJump=new Profile(Guid.NewGuid(),"qa-agentjump",host,cfg.TargetUser,cfg.TargetPort,""){AuthMode="agent",KeepAlive=15,ConnectTimeout=10,JumpProfileId=jumpKeyProfile.Id,UpdatedAt=now};
                state.Profiles.Add(pAgentJump);
                var jumpAgentProfile=new Profile(Guid.NewGuid(),"qa-bastion-agent",host,cfg.JumpKeyUser,cfg.JumpKeyPort,""){AuthMode="agent",KeepAlive=15,ConnectTimeout=10,UpdatedAt=now};
                var pJumpAgent=new Profile(Guid.NewGuid(),"qa-jumpagent",host,cfg.TargetUser,cfg.TargetPort,protectedKey.Path){AuthMode="key",KeepAlive=15,ConnectTimeout=10,JumpProfileId=jumpAgentProfile.Id,EncryptedPassphrase=SecretProtector.Protect(cfg.TargetProtectedPassphrase),UpdatedAt=now};
                state.Profiles.Add(jumpAgentProfile);state.Profiles.Add(pJumpAgent);
            }
        }
        if(cfg.JumpPwPort>0){
            var jumpPwProfile=new Profile(Guid.NewGuid(),"qa-bastion-pw",host,cfg.JumpPwUser,cfg.JumpPwPort,""){AuthMode="password",KeepAlive=15,ConnectTimeout=10,EncryptedPassword=SecretProtector.Protect(cfg.JumpPwPassword),UpdatedAt=now};
            var pJumpPw=new Profile(Guid.NewGuid(),"qa-jumppassword",host,cfg.TargetUser,cfg.TargetPort,protectedKey.Path){AuthMode="key",KeepAlive=15,ConnectTimeout=10,JumpProfileId=jumpPwProfile.Id,EncryptedPassphrase=SecretProtector.Protect(cfg.TargetProtectedPassphrase),UpdatedAt=now};
            state.Profiles.Add(jumpPwProfile);state.Profiles.Add(pJumpPw);
            secrets.Add(cfg.JumpPwPassword);
        }
        if(cfg.PasswordPort>0){
            var pPassword=new Profile(Guid.NewGuid(),"qa-password",host,cfg.PasswordUser,cfg.PasswordPort,""){AuthMode="password",KeepAlive=15,ConnectTimeout=10,EncryptedPassword=SecretProtector.Protect(cfg.PasswordSecret),UpdatedAt=now};
            state.Profiles.Add(pPassword);
            secrets.Add(cfg.PasswordSecret);
        }
        state.Save(statePath);
        string savedJson=await File.ReadAllTextAsync(statePath);
        Check(secrets.All(s=>!savedJson.Contains(s)),"live auth: no plaintext password or passphrase in desktop.json");
        SessionSecretStore.Clear();
        var loaded=DesktopState.Load(statePath);
        await ExecuteAuthMatrix(loaded,statePath,cfg,false);
        // Fresh process: proves DPAPI-stored secrets survive application restart.
        string? procExe=Environment.ProcessPath??throw new Exception("ProcessPath missing");
        var childPsi=new ProcessStartInfo(procExe){UseShellExecute=false,RedirectStandardOutput=true,RedirectStandardError=true,CreateNoWindow=true};
        if(Path.GetFileNameWithoutExtension(procExe).Equals("dotnet",StringComparison.OrdinalIgnoreCase)) childPsi.ArgumentList.Add(typeof(Program).Assembly.Location);
        childPsi.ArgumentList.Add("--auth-restart");
        childPsi.Environment["FLUX_TEST_AUTH_CONFIG"]=Environment.GetEnvironmentVariable("FLUX_TEST_AUTH_CONFIG")??"";
        using var child=Process.Start(childPsi)??throw new IOException("Cannot start restart test process");
        var childOutTask=child.StandardOutput.ReadToEndAsync();var childErrTask=child.StandardError.ReadToEndAsync();
        using var childCts=new CancellationTokenSource(120000);
        await child.WaitForExitAsync(childCts.Token);
        string childOut=await childOutTask,childErr=await childErrTask;
        foreach(string line in childOut.Split('\n',StringSplitOptions.RemoveEmptyEntries)) if(line.StartsWith("PASS ",StringComparison.Ordinal)) Console.WriteLine("RESTART "+line.Trim());
        if(child.ExitCode!=0){foreach(string line in childOut.Split('\n',StringSplitOptions.RemoveEmptyEntries)) if(!line.StartsWith("PASS ",StringComparison.Ordinal)) Console.WriteLine("CHILDOUT "+line.Trim());}
        Check(child.ExitCode==0&&childOut.Contains("AUTH_RESTART_OK"),"live auth: fresh process reconnect after restart"+(childErr.Length>0?" "+childErr.Replace("\n"," "):""));
        if(state.Profiles.Any(p=>p.Name=="qa-protected")){
            Check(loaded.Profiles.All(p=>p.Name!="qa-protected"||SecretProtector.Unprotect(p.EncryptedPassphrase)==cfg.TargetProtectedPassphrase),"live auth: DPAPI passphrase decrypts after reload");
        }
    }

    static async Task Run(bool fast){
        if(Environment.GetEnvironmentVariable("FLUX_TEST_AI")=="1"){await ProbeAiAsync();return;}
        string? askpassExe=Environment.GetEnvironmentVariable("FLUX_TEST_ASKPASS_EXE");
        if(!string.IsNullOrWhiteSpace(askpassExe)) SshCredentialResolver.AskPassExecutableOverride=askpassExe;
        if(Environment.GetEnvironmentVariable("FLUX_TEST_AUTH")=="1"){await RunAuthSuite();return;}
        var v=new VtScreen(20,5);v.Feed("\x1b[31");v.Feed("mЯ\x1b[3;4HZ");
        Check(v.Cells[0,0].Fore==0xcd3131 && v.Cells[0,0].Glyph=='Я' && v.Cells[2,3].Glyph=='Z',"SGR / CUP / Cyrillic");
        v.Feed("\x1b[?1049hA");Check(v.Cells[0,0].Glyph=='A',"alternate entry");v.Feed("\x1b[?1049l");Check(v.Cells[2,3].Glyph=='Z'&&v.X==4,"alternate restore");
        using var a=new Probe();using var b=new Probe();a.Expect("READY");b.Expect("READY");
        a.Pty.Resize(94,31);a.Pty.Send("Привет\r");a.Expect("ACK[Привет]");a.Expect("SIZE=94x31");
        b.Pty.Send("second\r");b.Expect("ACK[second]");Check(!a.Has("second")&&!b.Has("Привет"),"isolated sessions");
        a.Pty.Send("\x03");a.Expect("CANCEL_OK");
        using var p=Process.GetProcessById((int)a.Pty.Pid);using var q=Process.GetProcessById((int)b.Pty.Pid);
        a.Pty.Send("exit\r");Check(p.WaitForExit(8000)&&a.End.Wait(8000),"normal exit and EOF");
        b.Dispose();Check(q.WaitForExit(8000)&&b.End.Wait(8000),"close and EOF");
        foreach(var (name,arguments,command,expected) in new[]{
            ("cmd.exe","/d /q","echo %PROCESSOR_ARCHITECTURE%","AMD64"),
            (@"WindowsPowerShell\v1.0\powershell.exe","-NoProfile -NoLogo","Write-Output (11*13)","143"),
            ("wsl.exe","--exec /bin/sh","echo $((11*13))","143")}){
            using var shell=new Probe(Path.Combine(Environment.SystemDirectory,name),arguments);
            shell.Pty.Send(command+"\r");shell.Expect(expected);Console.WriteLine("PASS "+name);
        }

        string dir=Directory.CreateTempSubdirectory("FluxChecks").FullName;
        try{
            var p1=new Profile(Guid.NewGuid(),"example","example.org","alice",2222,Path.Combine(dir,"test key"));
            var state=new DesktopState{Russian=true,DefaultShell="CMD",FontSize=21};state.Profiles.Add(p1);
            state.Profiles[0]=p1 with{Name="edited"};state.Recent.Add(p1.Id.ToString());state.Workspaces.Add(new("desk",[p1.Id.ToString(),"CMD"]));
            string file=Path.Combine(dir,"data.json");state.Save(file);state=DesktopState.Load(file);
            Check(state.Profiles.Single().Name=="edited"&&state.DefaultShell=="CMD"&&state.FontSize==21&&state.Russian,"profile and preferences round trip");
            state.Forget(p1.Id);state.Save(file);Check(DesktopState.Load(file).Profiles.Count==0&&state.Recent.Count==0&&state.Workspaces.Single().Sessions.SequenceEqual(["CMD"])&&state.DeletedProfiles.ContainsKey(p1.Id.ToString()),"profile deletion, tombstone and workspace cleanup");
            try{(p1 with{Host="-oProxyCommand"}).Arguments();throw new Exception("accepted host option");}catch(FormatException){}
            File.WriteAllText(p1.Key,"");
            var p1Args=p1.Arguments();
            string p1Config=File.ReadAllText(p1Args[Array.IndexOf(p1Args,"-F")+1]);
            var ssh=new ProcessStartInfo(Path.Combine(Environment.SystemDirectory,@"OpenSSH\ssh.exe")){UseShellExecute=false,RedirectStandardOutput=true,RedirectStandardError=true,
                Arguments=WindowsArguments.Encode(new[]{"-G"}.Concat(p1Args))};
            using var proc=Process.Start(ssh)!;string cfg=proc.StandardOutput.ReadToEnd();proc.WaitForExit();
            Console.WriteLine("ssh -G exit "+proc.ExitCode+" "+string.Join(" | ",cfg.Split((char)10).Where(l=>l.StartsWith("port ")||l.StartsWith("identityfile ")||l.StartsWith("stricthostkeychecking "))));
            Check(proc.ExitCode==0&&cfg.Contains("port 2222")&&cfg.Contains("stricthostkeychecking ask")&&cfg.Contains("identityfile ")&&cfg.Replace("/","\\").Contains(p1.Key,StringComparison.OrdinalIgnoreCase),"OpenSSH effective config / key path / port / host checking");
            Check(p1Config.Contains("IdentityFile")&&!p1Args.Contains("-i"),"Per-connection OpenSSH config carries identity instead of shared CLI -i");
            LocalFiles.Create(dir,"Каталог");LocalFiles.Rename(Path.Combine(dir,"Каталог"),"Data");Check(Directory.Exists(Path.Combine(dir,"Data")),"folder create and rename");
            LocalFiles.Delete(Path.Combine(dir,"Data"));Check(!Directory.Exists(Path.Combine(dir,"Data")),"folder delete");
            try{LocalFiles.Child(dir,@"..\escape");throw new Exception("accepted traversal");}catch(IOException){}

            // ProxyJump + per-hop OpenSSH config generation with independent credentials
            var jumpId=Guid.NewGuid();
            var jump=new Profile(jumpId,"bastion","bastion.example.org","ops",2200,Path.Combine(dir,"jump_key")){AuthMode="key",KeepAlive=20,ConnectTimeout=9};
            var target=new Profile(Guid.NewGuid(),"target","10.0.0.5","root",22,Path.Combine(dir,"target_key")){AuthMode="key",JumpProfileId=jumpId,KeepAlive=15,ConnectTimeout=7,ReconnectAttempts=4,PersistentTmux=true,TmuxSession="flux_test"};
            var argState=new DesktopState();argState.Profiles.Add(jump);argState.Profiles.Add(target);
            string knownHostsArg=Path.Combine(dir,"known_hosts");
            var proxyLaunch=SshCommand.BuildLaunch(target,argState,false,remoteCommand:"echo ok",knownHostsPath:knownHostsArg);
            string proxyConfig=File.ReadAllText(proxyLaunch.ConfigPath!);
            var targetAlias=proxyConfig.Split('\n').First(l=>l.StartsWith("Host fluxshell-target-")).Split(' ')[1];
            var jumpAlias=proxyConfig.Split('\n').First(l=>l.StartsWith("Host fluxshell-jump-")).Split(' ')[1];
            Check(proxyLaunch.Arguments[0]=="-F"&&proxyLaunch.Arguments[1]==proxyLaunch.ConfigPath&&!proxyLaunch.Arguments.Contains("-J")&&!proxyLaunch.Arguments.Contains("-i"),"ProxyJump uses isolated config without shared CLI identities");
            Check(proxyConfig.Contains("Host "+targetAlias)&&proxyConfig.Contains("Host "+jumpAlias)&&proxyConfig.Contains("ProxyJump "+jumpAlias),"ProxyJump alias links target block to jump block");
            Check(proxyConfig.Contains("HostName 10.0.0.5")&&proxyConfig.Contains("HostName bastion.example.org")&&proxyConfig.Contains("Port 2200")&&proxyConfig.Contains("User ops"),"ProxyJump jump host/user/port in its own block");
            string targetBlock=proxyConfig.Split("Host "+jumpAlias)[0];
            string jumpBlock=proxyConfig.Split("Host "+jumpAlias)[1];
            Check(targetBlock.Contains("target_key")&&!targetBlock.Contains("jump_key")&&jumpBlock.Contains("jump_key")&&!jumpBlock.Contains("target_key"),"ProxyJump hops have different IdentityFile entries");
            Check(targetBlock.Contains("ServerAliveInterval 15")&&targetBlock.Contains("ConnectTimeout 7")&&targetBlock.Contains("StrictHostKeyChecking yes")&&targetBlock.Contains("BatchMode yes")&&jumpBlock.Contains("ConnectTimeout 9")&&jumpBlock.Contains("BatchMode yes"),"SSH keepalive/timeout/host-key/strict options per hop");
            string G(string alias){var gp=new ProcessStartInfo(Path.Combine(Environment.SystemDirectory,@"OpenSSH\ssh.exe")){UseShellExecute=false,RedirectStandardOutput=true,RedirectStandardError=true,Arguments=WindowsArguments.Encode(new[]{"-F",proxyLaunch.ConfigPath!,"-G",alias})};using var g=Process.Start(gp)!;string o=g.StandardOutput.ReadToEnd();g.WaitForExit();return o;}
            string gTarget=G(targetAlias),gJump=G(jumpAlias);
            Check(gTarget.Contains("proxyjump "+jumpAlias)&&gTarget.Replace("/","\\").Contains("target_key")&&gTarget.Contains("port 22")&&gTarget.Contains("user root"),"OpenSSH -G resolves target ProxyJump alias and target key");
            Check(gJump.Replace("/","\\").Contains("jump_key")&&gJump.Contains("port 2200")&&gJump.Contains("user ops")&&!gJump.Contains("proxyjump"),"OpenSSH -G resolves independent jump key/port/user");
            var secretJump=jump with{EncryptedPassphrase=SecretProtector.Protect("jump-passphrase")};
            var passwordTarget=target with{AuthMode="password",Key="",EncryptedPassword=SecretProtector.Protect("target-password")};
            var secretState=new DesktopState();secretState.Profiles.Add(secretJump);secretState.Profiles.Add(passwordTarget);
            var secretLaunch=SshCommand.BuildLaunch(passwordTarget,secretState,false,remoteCommand:"echo ok",knownHostsPath:knownHostsArg);
            string secretConfig=File.ReadAllText(secretLaunch.ConfigPath!);
            string secretTargetBlock=secretConfig.Split("Host fluxshell-jump-")[0];
            string secretJumpBlock=secretConfig.Split("Host fluxshell-jump-")[1];
            Check(secretTargetBlock.Contains("PubkeyAuthentication no")&&secretTargetBlock.Contains("password,keyboard-interactive"),"Password profile disables pubkey auth");
            Check(secretJumpBlock.Contains("IdentitiesOnly yes")&&secretJumpBlock.Contains("jump_key"),"Jump key profile keeps its own key auth");
            Check(!secretConfig.Contains("BatchMode yes")&&secretLaunch.Environment.ContainsKey("SSH_ASKPASS")&&secretLaunch.Environment.ContainsKey("FLUXSHELL_ASKPASS_PAYLOAD")&&secretLaunch.Environment["FLUXSHELL_ASKPASS"]=="1","Stored password/passphrase disables BatchMode and enables askpass");
            string protectedEnv=secretLaunch.Environment["FLUXSHELL_ASKPASS_PAYLOAD"];
            Check(!protectedEnv.Contains("jump-passphrase")&&!protectedEnv.Contains("target-password")&&SecretProtector.Unprotect(protectedEnv).Contains("jump-passphrase")&&SecretProtector.Unprotect(protectedEnv).Contains("target-password"),"Askpass payload is DPAPI-protected and carries both hop secrets");
            var askPayload=SshCredentialResolver.BuildPayload(passwordTarget,secretState);
            Check(SshCredentialResolver.ResolvePrompt("Enter passphrase for key '"+jump.Key+"': ",askPayload)=="jump-passphrase","Askpass resolves jump key passphrase by key path");
            Check(SshCredentialResolver.ResolvePrompt("root@10.0.0.5's password: ",askPayload)=="target-password","Askpass resolves target server password");
            Check(SshCredentialResolver.ResolvePrompt("Are you sure you want to continue connecting (yes/no/[fingerprint])? ",askPayload)=="","Askpass never auto-confirms host keys");
            var legacyEmptyKey=new Profile(Guid.NewGuid(),"legacy-key-empty","legacy.example.org","alice",22,""){AuthMode="key"};
            Check(SshAuthMode.Effective(legacyEmptyKey)=="agent","Legacy key profile with empty key falls back to SSH Agent");
            var legacyLaunch=SshCommand.BuildLaunch(legacyEmptyKey,new DesktopState(),false,remoteCommand:"echo ok",knownHostsPath:knownHostsArg);
            Check(!File.ReadAllText(legacyLaunch.ConfigPath!).Contains("IdentityFile")&&File.ReadAllText(legacyLaunch.ConfigPath!).Contains("PreferredAuthentications publickey"),"Legacy key-empty profile emits no empty IdentityFile");
            legacyLaunch.Cleanup();
            var plainLaunch=SshCommand.BuildLaunch(target,argState,false,remoteCommand:"echo ok",knownHostsPath:knownHostsArg);
            Check(!plainLaunch.Environment.ContainsKey("SSH_ASKPASS")&&plainLaunch.Arguments.Contains("echo ok"),"No stored secrets keeps askpass disabled");
            var protectedTarget=target with{EncryptedPassphrase=SecretProtector.Protect("target-passphrase")};
            var protectedState=new DesktopState();protectedState.Profiles.Add(jump);protectedState.Profiles.Add(protectedTarget);
            var protectedPayload=SshCredentialResolver.BuildPayload(protectedTarget,protectedState);
            Check(SshCredentialResolver.ResolvePrompt("Enter passphrase for key '"+target.Key+"': ",protectedPayload)=="target-passphrase"&&SshCredentialResolver.ResolvePrompt("Enter passphrase for key '"+jump.Key+"': ",protectedPayload)==""&&SshCredentialResolver.ResolvePrompt("Enter passphrase for key 'C:\\other\\unknown_key': ",protectedPayload)=="","Askpass does not leak a passphrase to the wrong key");
            Check(SshCommand.InteractiveTmuxCommand(target).Contains("tmux new-session -A -s 'flux_test'"),"persistent tmux command");
            try{SshCommand.BuildArguments(target with{JumpProfileId=Guid.NewGuid()},argState,false);throw new Exception("accepted missing jump");}catch(FormatException){}

            // DPAPI secrets
            string protectedValue=SecretProtector.Protect("super-secret-test-value");
            Check(protectedValue.Length>20&&!protectedValue.Contains("super-secret-test-value")&&SecretProtector.Unprotect(protectedValue)=="super-secret-test-value","DPAPI protect/unprotect round trip");
            Check(SecretProtector.Unprotect("not-base64")==""&&SecretProtector.Unprotect(protectedValue[..8]+"AAAA")=="","DPAPI rejects corrupt data");

            // SSH keys
            string keyDir=Path.Combine(dir,"keys");
            var generated=await SshKeyService.GenerateAsync(keyDir,"generated");
            Check(File.Exists(generated.Path)&&File.Exists(generated.Path+".pub"),"ED25519 key generation");
            string pub=await SshKeyService.ReadPublicKeyAsync(generated);
            Check(pub.StartsWith("ssh-ed25519 "),"public key export");
            Check(SshKeyService.List(keyDir).Count==1,"key listing");
            string pubFile=Path.Combine(dir,"import.pub");
            await File.WriteAllTextAsync(pubFile,await File.ReadAllTextAsync(generated.Path+".pub"));
            try{await SshKeyService.ImportAsync(keyDir,pubFile,"imported");throw new Exception("public key imported");}catch(IOException){}
            var imported=await SshKeyService.ImportAsync(keyDir,generated.Path,"imported");
            Check(File.Exists(imported.Path)&&SshKeyService.List(keyDir).Count==2,"OpenSSH private key import");
            // Protected and unprotected OpenSSH test keys; source key files must stay untouched.
            string protectedSource=Path.Combine(dir,"id_protected_test");
            string keygen=Path.Combine(Environment.SystemDirectory,@"OpenSSH\ssh-keygen.exe");
            var kg=new ProcessStartInfo(keygen){UseShellExecute=false,RedirectStandardOutput=true,RedirectStandardError=true};
            foreach(var kgArg in new[]{"-q","-t","ed25519","-N","Test Passphrase 42","-f",protectedSource,"-C","fluxshell-test"}) kg.ArgumentList.Add(kgArg);
            using(var kgp=Process.Start(kg)!){kgp.WaitForExit();Check(kgp.ExitCode==0,"protected OpenSSH test key generated");}
            byte[] sourcePrivateBefore=await File.ReadAllBytesAsync(protectedSource);
            byte[] sourcePublicBefore=await File.ReadAllBytesAsync(protectedSource+".pub");
            string sourcePubFields=string.Join(" ",(await File.ReadAllTextAsync(protectedSource+".pub")).Trim().Split(' ',StringSplitOptions.RemoveEmptyEntries).Take(2));
            var protectedImported=await SshKeyService.ImportAsync(keyDir,protectedSource,"protected_import");
            var protectedInfo=SshKeyService.List(keyDir).Single(k=>k.Name=="protected_import");
            Check(protectedInfo.Encrypted&&protectedInfo.Algorithm=="ssh-ed25519","Protected OpenSSH key detected on import");
            string KeyFields(string value)=>string.Join(" ",value.Trim().Split(' ',StringSplitOptions.RemoveEmptyEntries).Take(2));
            Check(KeyFields(protectedInfo.PublicKey)==sourcePubFields&&KeyFields(await SshKeyService.ReadPublicKeyAsync(protectedInfo))==sourcePubFields,"Protected key public key is available without decrypting private key");
            Check((await File.ReadAllBytesAsync(protectedSource)).SequenceEqual(sourcePrivateBefore)&&(await File.ReadAllBytesAsync(protectedSource+".pub")).SequenceEqual(sourcePublicBefore),"Import never modifies source key files");
            File.Delete(protectedImported.Path+".pub");
            var derivedInfo=SshKeyService.Inspect(keyDir,"protected_import");
            Check(derivedInfo is not null&&derivedInfo.Encrypted&&derivedInfo.PublicKey==sourcePubFields,"Encrypted OpenSSH key derives public key when .pub is absent");
            Check((await SshKeyService.ReadPublicKeyAsync(derivedInfo!))==sourcePubFields,"ReadPublicKeyAsync works for encrypted key without .pub");
            // Separate server password / key passphrase storage and DPAPI-at-rest checks.
            var sepId=Guid.NewGuid();
            var sepProfile=new Profile(sepId,"sep","example.org","alice",22,""){AuthMode="password",EncryptedPassword=SecretProtector.Protect("server-password-value"),EncryptedPassphrase=SecretProtector.Protect("key-passphrase-value")};
            var sepState=new DesktopState();sepState.Profiles.Add(sepProfile);
            string sepPath=Path.Combine(dir,"sep-state.json");sepState.Save(sepPath);
            string sepJson=await File.ReadAllTextAsync(sepPath);
            Check(!sepJson.Contains("server-password-value")&&!sepJson.Contains("key-passphrase-value"),"Passwords and passphrases are encrypted at rest");
            var sepLoaded=DesktopState.Load(sepPath);
            var (sepPw,sepPass)=SessionSecretStore.Resolve(sepLoaded.Profiles.Single());
            Check(sepPw=="server-password-value"&&sepPass=="key-passphrase-value","Stored SSH password and key passphrase decrypt separately");
            var transientId=Guid.NewGuid();
            var transientProfile=new Profile(transientId,"transient","example.org","alice",22,Path.Combine(dir,"id_protected_test")){AuthMode="key"};
            SessionSecretStore.Set(transientId,"transient-server-pw","transient-key-pass");
            var (tpw,tpass)=SessionSecretStore.Resolve(transientProfile);
            Check(tpw=="transient-server-pw"&&tpass=="transient-key-pass","Unremembered secrets stay only in process session store");
            SessionSecretStore.Remove(transientId);
            var (tpw2,tpass2)=SessionSecretStore.Resolve(transientProfile);
            Check(tpw2==""&&tpass2=="","Removing profile clears session secrets");
            // Legacy profiles (alpha.7) without passphrase/remember fields still load.
            string legacyProfileJson="{\"Id\":\""+Guid.NewGuid()+"\",\"Name\":\"legacy\",\"Host\":\"example.org\",\"User\":\"alice\",\"Port\":22,\"Key\":\""+Path.Combine(dir,"id_protected_test").Replace("\\","\\\\")+"\",\"AuthMode\":\"key\",\"EncryptedPassword\":\""+SecretProtector.Protect("legacy-password")+"\"}";
            string legacyJson="{\"Profiles\":["+legacyProfileJson+"]}";
            File.WriteAllText(Path.Combine(dir,"legacy.json"),legacyJson);
            var legacy=DesktopState.Load(Path.Combine(dir,"legacy.json"));
            Check(legacy.Profiles.Single().AuthMode=="key"&&legacy.Profiles.Single().EncryptedPassphrase==""&&SecretProtector.Unprotect(legacy.Profiles.Single().EncryptedPassword)=="legacy-password","Legacy alpha.7 profile migrates with password and key path intact");

            // QR
            string qrPayload=PairingQr.Build("192.168.1.20",47821,"123456","ABCDEF0123456789");
            Check(PairingQr.TryParse(qrPayload,out var qh,out int qp,out var qc,out var qf)&&qh=="192.168.1.20"&&qp==47821&&qc=="123456"&&qf=="ABCDEF0123456789","pairing QR URI");
            var qr=QrCode.Encode(qrPayload);
            int qs=qr.GetLength(0);
            Check(qs>=25&&((qs-17)%4==0)&&qr[0,0]&&qr[0,6]&&qr[6,0]&&qr[0,qs-1]&&qr[qs-1,0]&&qr[qs-8,8],"QR matrix finder/timing/dark module");
            try{QrCode.Encode(new string('x',400));throw new Exception("QR oversize accepted");}catch(ArgumentException){}

            // Sync merge: conflict + deletion tombstones + settings
            var idConflict=Guid.NewGuid();
            var sa=new DesktopState();sa.Profiles.Add(new Profile(idConflict,"A","h","u",22,""){UpdatedAt=100});
            var sb=new DesktopState();sb.Profiles.Add(new Profile(idConflict,"B","h","u",22,""){UpdatedAt=100});
            var ra=sa.MergeWith(sb.ToSyncPayload(),1000);var rb=sb.MergeWith(sa.ToSyncPayload(),1000);
            Check(ra.Conflicts==1&&rb.Conflicts==1&&ra.Profiles.Single().Name==rb.Profiles.Single().Name,"deterministic conflict resolution");
            var idDel=Guid.NewGuid();var sd=new DesktopState();sd.Profiles.Add(new Profile(idDel,"DeleteMe","h","u",22,""){UpdatedAt=100});
            var deletedPayload=sd.ToSyncPayload();deletedPayload.DeletedProfiles[idDel.ToString()]=200;deletedPayload.Profiles.Clear();
            var rd=sa.MergeWith(deletedPayload,500);Check(rd.Profiles.All(p=>p.Id!=idDel),"tombstone deletes profile");
            var remoteSettings=new SyncedSettings{DefaultShell="WSL",FontSize=19,ConfirmDelete=false,UpdatedAt=500};
            var settingsPayload=new SyncPayload{Settings=remoteSettings};var localSettings=new DesktopState{FontSize=15,DefaultShell="PowerShell",ConfirmDelete=true,SettingsUpdatedAt=100};
            var rs=localSettings.MergeWith(settingsPayload,600);Check(rs.Settings.FontSize==19&&rs.Settings.DefaultShell=="WSL"&&!rs.Settings.ConfirmDelete,"compatible settings merge");

            // Sync pairing / mutual auth / sync / discovery / revoke
            string dirA=Path.Combine(dir,"syncA"),dirB=Path.Combine(dir,"syncB");Directory.CreateDirectory(dirA);Directory.CreateDirectory(dirB);
            using var idA=DeviceIdentity.LoadOrCreate(dirA);using var idB=DeviceIdentity.LoadOrCreate(dirB);
            Check(idA.PublicKeySpki!=idB.PublicKeySpki&&idA.ShortFingerprint.Length==16,"device identity creation and fingerprint");
            var stateA=new DesktopState{DeviceId=Guid.NewGuid().ToString("N"),DeviceName="Desktop A"};
            var stateB=new DesktopState{DeviceId=Guid.NewGuid().ToString("N"),DeviceName="Desktop B"};
            var trustedB=new Dictionary<string,(string Name,string Key)>();
            var discoveryPort=FreeUdpPort();
            await using var serverB=new SyncServer(idB,stateB.DeviceId,stateB.DeviceName,0,
                payload=>{var m=stateB.MergeWith(payload,DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());stateB.ApplyMerge(m);return(stateB.ToSyncPayload(),m.Conflicts,m.Added,m.Updated,m.Removed);},
                id=>trustedB.TryGetValue(id,out var t)?new SyncDevice(id,t.Name,t.Key,"127.0.0.1",0,1,1):null,
                d=>trustedB[d.Id]=(d.Name,d.PublicKey),discoveryPort);
            serverB.Error += msg => Console.WriteLine("SERVER_ERROR " + msg);
            try{await SyncClient.PairAsync("127.0.0.1",serverB.Port,"000000",idB.ShortFingerprint,idA,stateA.DeviceId,stateA.DeviceName,CancellationToken.None);throw new Exception("wrong pairing code accepted");}catch(IOException){}
            var (deviceB,confirmation)=await SyncClient.PairAsync("127.0.0.1",serverB.Port,serverB.PairingCode,idB.ShortFingerprint,idA,stateA.DeviceId,stateA.DeviceName,CancellationToken.None);
            Check(deviceB.Id==stateB.DeviceId&&deviceB.PublicKey==idB.PublicKeySpki&&trustedB.ContainsKey(stateA.DeviceId)&&confirmation.Contains(idB.ShortFingerprint),"mutual pairing with one-time code and pinned TLS key");
            var pa=new Profile(Guid.NewGuid(),"From A","a.example","alice",22,""){Group="Prod",UpdatedAt=DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()};
            var pb=new Profile(Guid.NewGuid(),"From B","b.example","bob",22,""){Group="Stage",UpdatedAt=DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()};
            stateA.Profiles.Add(pa);stateB.Profiles.Add(pb);
            var (respPayload,conflicts,added,updated,removed,_)=await SyncClient.SyncAsync(deviceB,idA,stateA.DeviceId,stateA.ToSyncPayload(),CancellationToken.None);
            var mergeA=stateA.MergeWith(respPayload,DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());stateA.ApplyMerge(mergeA);
            Check(stateA.Profiles.Any(p=>p.Name=="From A")&&stateA.Profiles.Any(p=>p.Name=="From B")&&stateB.Profiles.Any(p=>p.Name=="From A")&&stateB.Profiles.Any(p=>p.Name=="From B"),"two-way profile sync");
            Check(stateB.Profiles.Single(p=>p.Id==pa.Id).SanitizedForSync().Key==""&&stateB.Profiles.All(p=>p.EncryptedPassword==""),"sync never transfers keys or secrets");
            stateA.Forget(pa.Id);stateB.Forget(pb.Id);
            await SyncClient.SyncAsync(deviceB,idA,stateA.DeviceId,stateA.ToSyncPayload(),CancellationToken.None);
            stateB.ApplyMerge(stateB.MergeWith(stateA.ToSyncPayload(),DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
            Check(!stateB.Profiles.Any(p=>p.Id==pa.Id),"profile deletion propagates through tombstones");
            var found=await SyncDiscovery.DiscoverAsync(stateA.DeviceId,stateA.DeviceName,1,discoveryPort,2500);
            Check(found.Any(d=>d.DeviceId==stateB.DeviceId&&d.SyncPort==serverB.Port),"LAN discovery responder");
            trustedB.Remove(stateA.DeviceId);
            try{await SyncClient.SyncAsync(deviceB,idA,stateA.DeviceId,stateA.ToSyncPayload(),CancellationToken.None);throw new Exception("revoked device synced");}catch(IOException){}
            Check(true,"revoked device rejected by server");

            // Sync 2.0 / E2EE v2 / Relay transport
            await RunV2Checks(Path.Combine(dir, "v2"));

            // Monitoring parser fixture (real Linux output format)
            var mon=new MonitorSession();
            string fixture="""
#CPU
cpu  100 0 50 850 0 0 0 0
#MEM
MemTotal:       2048000 kB
MemAvailable:    512000 kB
SwapTotal:       1024000 kB
SwapFree:         512000 kB
#DISK
Filesystem 1024-blocks Used Available Capacity Mounted on
/dev/sda1 100000 40000 60000 40% /
#NET
Inter-|   Receive                                                |  Transmit
 face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed
    lo: 1000 1 0 0 0 0 0 0 1000 1 0 0 0 0 0 0
  eth0: 5000 5 0 0 0 0 0 0 2500 3 0 0 0 0 0 0
#UPTIME
3661.50 100.00
#LOAD
0.15 0.25 0.35 1/100 123
#TEMP
/sys/class/thermal/thermal_zone0/temp|45000
#PROCS
  101 sshd 1.5 0.4 /usr/sbin/sshd -D
#SERVICES
ssh.service loaded active running OpenBSD Secure Shell server
#DOCKER
Cannot connect to the Docker daemon
#DOCKERSTATS
#PODMAN
#PODMANSTATS
""";
            var snap1=mon.Parse(fixture,DateTimeOffset.UnixEpoch.AddSeconds(10));
            var snap2=mon.Parse(fixture.Replace("cpu  100 0 50 850 0 0 0 0","cpu  150 0 70 880 0 0 0 0"),DateTimeOffset.UnixEpoch.AddSeconds(12));
            Check(snap1.Memory.TotalKb==2048000&&Math.Abs(snap1.Memory.RamPercent-75)<0.01&&snap1.Disks.Single().Mount=="/"&&snap1.UptimeSeconds==3661.5,"monitoring parser memory/disk/uptime");
            Check(snap1.Temperatures.Single().Celsius==45&&snap1.Processes.Single().Pid==101&&snap1.Services.Single().Unit=="ssh.service"&&snap1.Warnings.Any(w=>w.StartsWith("docker:")),"monitoring parser temp/process/service/container warning");
            Check(snap1.CpuPercent is null&&snap2.CpuPercent is double cpu2&&cpu2>65&&cpu2<75,"CPU delta calculation");

            // Compatible API streaming integration over real local HTTP
            int apiPort=FreeTcpPort();
            var listener=new HttpListener();listener.Prefixes.Add($"http://127.0.0.1:{apiPort}/");listener.Start();
            var serverTask=Task.Run(async()=>{
                var ctx=await listener.GetContextAsync();
                string body=await new StreamReader(ctx.Request.InputStream,Encoding.UTF8).ReadToEndAsync();
                Check(ctx.Request.Headers["Authorization"]=="Bearer sk-test-secret"&&body.Contains("\"model\":\"test-model\""),"API request auth/model");
                ctx.Response.StatusCode=200;ctx.Response.ContentType="text/event-stream";
                await using var w=new StreamWriter(ctx.Response.OutputStream,new UTF8Encoding(false));
                await w.WriteLineAsync("data: {\"choices\":[{\"delta\":{\"content\":\"Hello \"}}]}");
                await w.WriteLineAsync("data: {\"choices\":[{\"delta\":{\"content\":\"world\"}}]}");
                await w.WriteLineAsync("data: {\"choices\":[],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":5,\"total_tokens\":17,\"cost\":0.00042}}");
                await w.WriteLineAsync("data: [DONE]");
                await w.FlushAsync();ctx.Response.Close();listener.Stop();
            });
            await using var apiClient=new CompatibleApiClient($"http://127.0.0.1:{apiPort}","sk-test-secret","test-model","system",1,2);
            string streamed="";var deltas=0;apiClient.EventReceived+=ev=>{if(ev.Kind==AiEventKind.TextDelta){streamed+=ev.Text;deltas++;}};
            await apiClient.ConnectAsync("",false,null,CancellationToken.None);
            var turn=await apiClient.RunTurnAsync("hi",CancellationToken.None);
            await serverTask;
            Check(streamed=="Hello world"&&deltas==2&&turn.Outcome=="completed"&&turn.InputTokens==12&&turn.OutputTokens==5&&Math.Abs((turn.CostUsd??0)-0.00042)<1e-9,"streaming compatible API + usage/cost");
            state.EncryptedAiKey=SecretProtector.Protect("sk-test-secret");
            state.Save(file);
            string savedJson=await File.ReadAllTextAsync(file);
            Check(!savedJson.Contains("sk-test-secret")&&SecretProtector.Unprotect(DesktopState.Load(file).EncryptedAiKey)=="sk-test-secret","API key encrypted at rest in state");
            string convId=AiHistoryStore.Save(state,null,"Test chat","api","api","/tmp","", "secret transcript",12,5,0.001);
            string historyJson=await File.ReadAllTextAsync(file);state.Save(file);historyJson=await File.ReadAllTextAsync(file);
            Check(!historyJson.Contains("secret transcript")&&AiHistoryStore.LoadTranscript(state.AiHistory.Single(c=>c.Id==convId))=="secret transcript","AI history encrypted at rest");
            Check(state.AiTotalInputTokens==12&&state.AiTotalOutputTokens==5&&Math.Abs(state.AiTotalCostUsd-0.001)<1e-9,"AI token/cost statistics");

            // Live SSH integration (optional, enabled by env var)
            string? liveKey=Environment.GetEnvironmentVariable("FLUX_TEST_SSH_KEY");
            if(!string.IsNullOrWhiteSpace(liveKey)){
                string host=Environment.GetEnvironmentVariable("FLUX_TEST_SSH_HOST")??"127.0.0.1";
                int port=int.Parse(Environment.GetEnvironmentVariable("FLUX_TEST_SSH_PORT")??"22022");
                string user=Environment.GetEnvironmentVariable("FLUX_TEST_SSH_USER")??"bars";
                string sshDir=Path.Combine(dir,"live");Directory.CreateDirectory(sshDir);
                var hostKeys=await SshKeyService.ScanHostAsync(host,port);Check(hostKeys.Count>0,"live: host key scan");
                SshKeyService.TrustHostKeys(sshDir,hostKeys);
                string knownHosts=SshKeyService.KnownHosts(sshDir);
                var liveProfile=new Profile(Guid.NewGuid(),"live",host,user,port,liveKey){AuthMode="key",KeepAlive=15,ConnectTimeout=10};
                var liveState=new DesktopState();liveState.Profiles.Add(liveProfile);
                await using(var sftp=await SftpClient.ConnectAsync(liveProfile,liveState,knownHosts)){
                    var home=await sftp.ListAsync(sftp.Home);
                    Check(home.Count>0,"live SFTP: list home");
                    string remoteDir="/"+(sftp.Home.Trim('/').Length>0?sftp.Home.Trim('/')+"/": "")+".fluxshell-check-"+Guid.NewGuid().ToString("N")[..8];
                    await sftp.MakeDirectoryAsync(remoteDir);
                    string localSource=Path.Combine(dir,"upload.txt");string text="FluxShell SFTP test "+Guid.NewGuid();
                    await File.WriteAllTextAsync(localSource,text);
                    await sftp.UploadAsync(localSource,remoteDir+"/file.txt",null);
                    string localDest=Path.Combine(dir,"download.txt");
                    await sftp.DownloadAsync(remoteDir+"/file.txt",localDest,null);
                    Check(await File.ReadAllTextAsync(localDest)==text,"live SFTP: upload/download round trip");
                    var listed=await sftp.ListAsync(remoteDir);Check(listed.Single().Name=="file.txt"&&listed.Single().Size==Encoding.UTF8.GetByteCount(text)&&listed.Single().PermissionsText.Length==10,"live SFTP: list/permissions/size");
                    await sftp.CopyFileAsync(remoteDir+"/file.txt",remoteDir+"/copy.txt",false,null);
                    await sftp.RenameAsync(remoteDir+"/copy.txt",remoteDir+"/renamed.txt",false);
                    var search=await sftp.SearchAsync(remoteDir,"renamed",2,100);
                    Check(search.Count==1&&search[0].Name=="renamed.txt","live SFTP: copy/rename/search");
                    var bytes=await sftp.ReadAllBytesAsync(remoteDir+"/renamed.txt",4096);
                    Check(Encoding.UTF8.GetString(bytes)==text,"live SFTP: read file");
                    await sftp.WriteAllBytesAsync(remoteDir+"/renamed.txt",Encoding.UTF8.GetBytes("updated"),true);
                    Check(await sftp.ReadAllBytesAsync(remoteDir+"/renamed.txt",4096).ContinueWith(t=>Encoding.UTF8.GetString(t.Result))=="updated","live SFTP: safe overwrite save");
                    await sftp.ChmodAsync(remoteDir+"/renamed.txt",0x180);
                    var afterChmod=await sftp.LStatAsync(remoteDir+"/renamed.txt");Check((afterChmod!.Permissions&0x1FF)==0x180,"live SFTP: chmod");
                    await sftp.RemoveAsync(remoteDir+"/renamed.txt");
                    await sftp.RemoveAsync(remoteDir+"/file.txt");
                    await sftp.RemoveDirectoryAsync(remoteDir);
                }
                // ProxyJump effective OpenSSH config (resolved through a saved jump profile)
                var jumpProfile=liveProfile with{Id=Guid.NewGuid(),Name="jump",Host="localhost"};
                var targetProfile=liveProfile with{Id=Guid.NewGuid(),Name="target",JumpProfileId=jumpProfile.Id};
                liveState.Profiles.Add(jumpProfile);liveState.Profiles.Add(targetProfile);
                var liveProxyLaunch=SshCommand.BuildLaunch(targetProfile,liveState,false,remoteCommand:"true",knownHostsPath:knownHosts);
                string liveProxyCfg=File.ReadAllText(liveProxyLaunch.ConfigPath!);
                string liveProxyAlias=liveProxyCfg.Split('\n').First(l=>l.StartsWith("Host fluxshell-target-")).Split(' ')[1];
                string liveProxyJumpAlias=liveProxyCfg.Split('\n').First(l=>l.StartsWith("Host fluxshell-jump-")).Split(' ')[1];
                var sshG=new ProcessStartInfo(Path.Combine(Environment.SystemDirectory,@"OpenSSH\ssh.exe")){UseShellExecute=false,RedirectStandardOutput=true,RedirectStandardError=true,
                    Arguments=WindowsArguments.Encode(new[]{"-F",liveProxyLaunch.ConfigPath!,"-G",liveProxyAlias})};
                using(var gproc=Process.Start(sshG)!){string gcfg=gproc.StandardOutput.ReadToEnd();gproc.WaitForExit();
                    string gerr=gproc.StandardError.ReadToEnd();
                    Check(gproc.ExitCode==0&&gcfg.Contains("proxyjump "+liveProxyJumpAlias)&&gcfg.Contains("port 22022"),"live ProxyJump effective OpenSSH config");}
                liveProxyLaunch.Cleanup();
                // tmux persistent session
                string tmuxName="flux_check_"+Guid.NewGuid().ToString("N")[..6];
                var tmuxNew=await SshRunner.RunAsync(liveProfile,liveState,$"tmux new-session -d -s {tmuxName} 'sleep 20'",knownHosts,15000,65536);
                var tmuxCheck=await SshRunner.RunAsync(liveProfile,liveState,$"tmux has-session -t {tmuxName}",knownHosts,15000,65536);
                Check(tmuxNew.ExitCode==0&&tmuxCheck.ExitCode==0,"live tmux persistent session create/check");
                await SshRunner.RunAsync(liveProfile,liveState,$"tmux kill-session -t {tmuxName}",knownHosts,15000,65536);
                // Live monitoring reads real /proc data
                var liveMon=new MonitorSession();
                var first=await liveMon.SampleAsync(liveProfile,liveState,knownHosts);
                await Task.Delay(300);
                var second=await liveMon.SampleAsync(liveProfile,liveState,knownHosts);
                Check(second.Memory.TotalKb>0&&second.Disks.Count>0&&second.Processes.Count>0&&second.UptimeSeconds>0,"live monitoring real data");
                Check(second.CpuPercent is not null,"live monitoring CPU delta");
            }
        }finally{try{Directory.Delete(dir,true);}catch{}}
        if(fast){Console.WriteLine("PASS fast mode (lifecycle skipped)");return;}
        int cycles=0;var timer=Stopwatch.StartNew();
        do{using var probe=new Probe();using var root=Process.GetProcessById((int)probe.Pty.Pid);
            using var descendant=Process.GetProcessById(probe.Descendant());probe.Dispose();
            if(!root.WaitForExit(8000)||!descendant.WaitForExit(8000)||!probe.End.Wait(8000))throw new Exception("surviving process or pipe");
            cycles++;
        }while(timer.Elapsed<TimeSpan.FromMinutes(2));Check(true,$"lifecycle {cycles} roots and descendants, {timer.Elapsed}");
    }
}
