using System.ComponentModel;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using Microsoft.Win32.SafeHandles;

namespace FluxShell.Desktop;

internal sealed class ConPty : IDisposable
{
    [StructLayout(LayoutKind.Sequential)] struct Startup {
        internal int size;
        internal IntPtr reserved, desktop, title;
        internal int x,y,width,height,columns,rows,fill,flags;
        internal short show, reservedSize;
        internal IntPtr reserved2,input,output,error,attributes;
    }
    [StructLayout(LayoutKind.Sequential)] struct ProcessInfo { internal IntPtr process, thread; internal uint pid, tid; }
    [DllImport("kernel32",SetLastError=true)] static extern bool CreatePipe(out SafeFileHandle read,out SafeFileHandle write,IntPtr security,int size);
    [DllImport("kernel32")] static extern int CreatePseudoConsole(int size, SafeFileHandle input,SafeFileHandle output,uint flags,out IntPtr console);
    [DllImport("kernel32")] static extern int ResizePseudoConsole(IntPtr console,int size);
    [DllImport("kernel32")] static extern void ClosePseudoConsole(IntPtr console);
    [DllImport("kernel32",SetLastError=true)] static extern bool InitializeProcThreadAttributeList(IntPtr list,int count,int flags,ref nuint size);
    [DllImport("kernel32",SetLastError=true)] static extern bool UpdateProcThreadAttribute(IntPtr list,uint flags,nuint key,IntPtr value,nuint size,IntPtr previous,IntPtr length);
    [DllImport("kernel32")] static extern void DeleteProcThreadAttributeList(IntPtr list);
    [DllImport("kernel32",CharSet=CharSet.Unicode,SetLastError=true)] static extern bool CreateProcessW(string app,StringBuilder cmd,IntPtr ps,IntPtr ts,bool inherit,uint flags,IntPtr env,string cwd,ref Startup startup,out ProcessInfo info);
    [DllImport("kernel32")] static extern bool CloseHandle(IntPtr handle);
    [DllImport("kernel32")] static extern uint GetExitCodeProcess(IntPtr process,out uint code);
    [DllImport("kernel32")] static extern uint WaitForSingleObject(IntPtr handle,uint ms);
    [DllImport("kernel32",SetLastError=true)] static extern IntPtr CreateJobObjectW(IntPtr attributes,IntPtr name);
    [DllImport("kernel32",SetLastError=true)] static extern bool AssignProcessToJobObject(IntPtr job,IntPtr process);
    [DllImport("kernel32")] static extern bool TerminateJobObject(IntPtr job,uint code);
    [DllImport("kernel32")] static extern bool TerminateProcess(IntPtr process,uint code);
    [DllImport("kernel32",SetLastError=true)] static extern uint ResumeThread(IntPtr thread);
    IntPtr console,process,job;
    FileStream? input,output;
    internal uint Pid { get; private set; }
    static int Size(int cols,int rows)=>Math.Clamp(cols,1,32767)|(Math.Clamp(rows,1,32767)<<16);
    static void Check(bool success){if(!success)throw new Win32Exception(Marshal.GetLastWin32Error());}
    static IntPtr BuildEnvironmentBlock(IReadOnlyDictionary<string,string> overrides) {
        var vars=new SortedDictionary<string,string>(StringComparer.OrdinalIgnoreCase);
        foreach(System.Collections.DictionaryEntry entry in Environment.GetEnvironmentVariables()) {
            string key=(string)entry.Key;
            string? value=entry.Value?.ToString();
            if(key.Length==0||key.Contains('\0')||key.Contains('=')||value is null||value.Contains('\0')) continue;
            if(!overrides.ContainsKey(key)) vars[key]=value;
        }
        foreach(var pair in overrides) {
            if(pair.Key.Length==0||pair.Key.Contains('\0')||pair.Key.Contains('=')||pair.Value.Contains('\0')) continue;
            vars[pair.Key]=pair.Value;
        }
        var sb=new StringBuilder();
        foreach(var pair in vars) sb.Append(pair.Key).Append('=').Append(pair.Value).Append('\0');
        sb.Append('\0');
        byte[] bytes=Encoding.Unicode.GetBytes(sb.ToString());
        IntPtr ptr=Marshal.AllocHGlobal(bytes.Length+2);
        Marshal.Copy(bytes,0,ptr,bytes.Length);
        Marshal.WriteInt16(ptr,bytes.Length,0);
        return ptr;
    }
    internal ConPty(string app,string args,int cols,int rows,IReadOnlyDictionary<string,string>? environment=null) {
        try {
            Check(CreatePipe(out var childIn,out var hostIn,0,0));
            using(childIn) {
                input=new FileStream(hostIn,FileAccess.Write);
                Check(CreatePipe(out var hostOut,out var childOut,0,0));
                using(childOut) {
                    output=new FileStream(hostOut,FileAccess.Read);
                    Marshal.ThrowExceptionForHR(CreatePseudoConsole(Size(cols,rows),childIn,childOut,0,out console));
                }
            }
            nuint bytes=0;
            InitializeProcThreadAttributeList(0,1,0,ref bytes);
            var list=Marshal.AllocHGlobal((nint)bytes);
            try {
                Check(InitializeProcThreadAttributeList(list,1,0,ref bytes));
                try {
                    Check(UpdateProcThreadAttribute(list,0,0x20016,console,(nuint)IntPtr.Size,0,0));
                    var si=new Startup{size=Marshal.SizeOf<Startup>(),attributes=list,flags=0x100};
                    job=CreateJobObjectW(0,0);Check(job!=0);
                    IntPtr envBlock=0;
                    ProcessInfo pi;
                    try {
                        if(environment is not null) envBlock=BuildEnvironmentBlock(environment);
                        Check(CreateProcessW(app,new StringBuilder("\""+app+"\" "+args),0,0,false,0x80404,envBlock,Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),ref si,out pi));
                    } finally { if(envBlock!=0) Marshal.FreeHGlobal(envBlock); }
                    process=pi.process;Pid=pi.pid;
                    try{Check(AssignProcessToJobObject(job,process));Check(ResumeThread(pi.thread)!=uint.MaxValue);}
                    catch{TerminateProcess(process,1);throw;}finally{CloseHandle(pi.thread);}
                } finally {DeleteProcThreadAttributeList(list);}
            } finally {Marshal.FreeHGlobal(list);}
        } catch {Dispose();throw;}
    }
    Task? drainTask;
    internal void Run(Action<string> receive,Action ended) {
        var stream=output!;
        drainTask=Task.Run(()=> {
            using var reader=new StreamReader(stream,new UTF8Encoding(false),false,4096,true);
            var chars=new char[4096];
            try {int n;while((n=reader.Read(chars,0,chars.Length))>0)receive(new string(chars,0,n));}
            catch(IOException){} catch(ObjectDisposedException){} finally {ended();}
        });
        // Closing HPCON after the root exits delivers EOF to the drain thread.
        var handle=process;
        _=Task.Run(()=>{lock(exitLock){if(process!=handle)return;while(!closing && WaitForSingleObject(handle,100)==258){}}
            if(!closing) Dispose();});
    }
    readonly object exitLock=new();
    volatile bool closing;
    internal void Send(string value){lock(this){if(!closing){input!.Write(Encoding.UTF8.GetBytes(value));input.Flush();}}}
    internal void Resize(int cols,int rows){lock(this){if(!closing)Marshal.ThrowExceptionForHR(ResizePseudoConsole(console,Size(cols,rows)));}}
    public void Dispose(){
        Task? drain;
        FileStream? outStream;
        lock(this){
            if(closing)return;closing=true;
            if(job!=0){TerminateJobObject(job,0);CloseHandle(job);job=0;}
            input?.Dispose();input=null;
            if(console!=0){ClosePseudoConsole(console);console=0;}
            lock(exitLock){if(process!=0){CloseHandle(process);process=0;}}
            drain=drainTask;outStream=output;
        }
        // Let the reader drain everything ClosePseudoConsole flushed before closing the pipe.
        if(drain is not null){try{drain.Wait(1500);}catch{}}
        outStream?.Dispose();
        output=null;
    }
}
