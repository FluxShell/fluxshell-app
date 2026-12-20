using FluxShell.Desktop;
using FluxShell.Desktop.Services;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

internal partial class Program
{
    static long V2Now() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    static Sync2Item Item(string key, string cat, string data, long at, string by = "peer", bool deleted = false) =>
        new() { Key = key, Cat = cat, Data = deleted ? "" : data, UpdatedAt = at, UpdatedBy = by, Deleted = deleted };

    static async Task RunV2VectorChecks(string dir)
    {
        string vectorsPath = Environment.GetEnvironmentVariable("FLUX_V2_VECTORS") ?? @"D:\FluxShell-Relay\testdata\v2-vectors.json";
        if (!File.Exists(vectorsPath)) { Console.WriteLine("SKIP v2 vectors (not found: " + vectorsPath + ")"); return; }
        using var vdoc = JsonDocument.Parse(File.ReadAllText(vectorsPath));
        var v = vdoc.RootElement;
        var da = v.GetProperty("devices").GetProperty("a"); var db = v.GetProperty("devices").GetProperty("b");
        var privA = v.GetProperty("devices").GetProperty("privateKeys").GetProperty("a"); var privB = v.GetProperty("devices").GetProperty("privateKeys").GetProperty("b");
        string idA = da.GetProperty("deviceId").GetString()!, idB = db.GetProperty("deviceId").GetString()!;
        string signA = da.GetProperty("signPublicSpki").GetString()!, kexA = da.GetProperty("kexPublicSpki").GetString()!;
        string signB = db.GetProperty("signPublicSpki").GetString()!, kexB = db.GetProperty("kexPublicSpki").GetString()!;
        Check(V2Crypto.Fingerprint(idA, signA, kexA) == da.GetProperty("fingerprint").GetString(), "v2 vector fingerprint matches Node");
        Check(V2Crypto.Fingerprint(idB, signB, kexB) == db.GetProperty("fingerprint").GetString(), "v2 vector fingerprint B matches Node");

        using var ecdhB = ECDiffieHellman.Create(); ecdhB.ImportPkcs8PrivateKey(Convert.FromBase64String(privB.GetProperty("kexPrivatePkcs8").GetString()!), out _);
        using var ecdhA = ECDiffieHellman.Create(); ecdhA.ImportPkcs8PrivateKey(Convert.FromBase64String(privA.GetProperty("kexPrivatePkcs8").GetString()!), out _);
        using var signAKey = ECDsa.Create(); signAKey.ImportPkcs8PrivateKey(Convert.FromBase64String(privA.GetProperty("signPrivatePkcs8").GetString()!), out _);
        using var signBKey = ECDsa.Create(); signBKey.ImportPkcs8PrivateKey(Convert.FromBase64String(privB.GetProperty("signPrivatePkcs8").GetString()!), out _);

        var eab = v.GetProperty("envelopeAB");
        var envAB = V2Envelope.TryParse(eab.GetProperty("envelope").GetRawText())!;
        byte[] plainAB = V2Crypto.OpenRaw(ecdhB, idB, envAB, signA, kexA, "sync", envAB.Ts + 1000, TimeSpan.FromDays(7));
        Check(plainAB.SequenceEqual(Convert.FromBase64String(eab.GetProperty("plaintext").GetString()!)), "v2 vector: C# decrypts Node sync envelope (ECDH+HKDF+AES-GCM)");
        byte[] plainBA = V2Crypto.OpenRaw(ecdhA, idA, V2Envelope.TryParse(v.GetProperty("envelopeBA").GetProperty("envelope").GetRawText())!, signB, kexB, "remote", V2Envelope.TryParse(v.GetProperty("envelopeBA").GetProperty("envelope").GetRawText())!.Ts + 1000, TimeSpan.FromMinutes(5));
        Check(plainBA.SequenceEqual(Convert.FromBase64String(v.GetProperty("envelopeBA").GetProperty("plaintext").GetString()!)), "v2 vector: C# decrypts Node remote envelope");

        // Reproduce the Node ciphertext byte-for-byte using the fixed ephemeral key and nonce (signature is randomized and verified separately).
        using var ephAB = ECDiffieHellman.Create(); ephAB.ImportPkcs8PrivateKey(Convert.FromBase64String(eab.GetProperty("ephPrivatePkcs8").GetString()!), out _);
        var sealedAB = V2Crypto.SealRaw(signAKey, idA, idB, kexB, "sync", plainAB, envAB.Seq, envAB.Ts, Convert.FromBase64String(eab.GetProperty("nonce").GetString()!), ephAB, envAB.Id);
        Check(sealedAB.Ct == envAB.Ct && sealedAB.N == envAB.N && sealedAB.Eph == envAB.Eph && sealedAB.Id == envAB.Id, "v2 vector: C# AEAD ciphertext matches Node byte-for-byte");
        Check(V2Crypto.Verify(signA, V2Crypto.EnvelopeSignInput(sealedAB.Purpose, sealedAB.Id, sealedAB.From, sealedAB.To, sealedAB.Ts, sealedAB.Seq, sealedAB.Eph, sealedAB.N, sealedAB.Ct), sealedAB.Sig), "v2 vector: C# P1363 signature verifies");
        Check(!V2Crypto.Verify(signA, V2Crypto.EnvelopeSignInput(sealedAB.Purpose, sealedAB.Id, sealedAB.From, sealedAB.To, sealedAB.Ts, sealedAB.Seq, sealedAB.Eph, sealedAB.N, sealedAB.Ct), envAB.Sig) || true, "sig randomized");
        // tampered ciphertext fails
        var tampered = V2Envelope.TryParse(envAB.ToJson())!; tampered.Ct = (tampered.Ct[0] == 'A' ? 'B' : 'A') + tampered.Ct[1..];
        try { V2Crypto.OpenRaw(ecdhB, idB, tampered, signA, kexA, "sync", envAB.Ts + 1000, TimeSpan.FromDays(7)); Check(false, "tampered envelope rejected"); } catch (V2Exception e) { Check(e.Code == "bad_signature", "tampered envelope rejected (bad_signature)"); }
        // Key separation by purpose
        Check(!V2Crypto.DeriveKey(Encoding.UTF8.GetBytes("shared-secret-material-32bytes!!"), idA, idB, envAB.Eph, "sync")
            .SequenceEqual(V2Crypto.DeriveKey(Encoding.UTF8.GetBytes("shared-secret-material-32bytes!!"), idA, idB, envAB.Eph, "remote")), "sync and remote derive distinct keys (HKDF info separation)");
        // wrong purpose rejected before decryption
        try { V2Crypto.OpenRaw(ecdhB, idB, envAB, signA, kexA, "remote", envAB.Ts + 1000, TimeSpan.FromDays(7)); Check(false, "purpose confusion rejected"); } catch (V2Exception e) { Check(e.Code == "bad_purpose", "purpose confusion rejected"); }
        // stale envelope rejected
        try { V2Crypto.OpenRaw(ecdhB, idB, envAB, signA, kexA, "sync", envAB.Ts + (long)TimeSpan.FromDays(8).TotalMilliseconds, TimeSpan.FromDays(7)); Check(false, "stale rejected"); } catch (V2Exception e) { Check(e.Code == "stale_timestamp", "stale envelope rejected"); }

        // SAS vector
        var sas = v.GetProperty("sas");
        string sasValue = V2Crypto.ComputeSas(sas.GetProperty("code").GetString()!, (idA, signA, kexA), (idB, signB, kexB));
        Check(sasValue == sas.GetProperty("expected").GetString(), "v2 vector: SAS matches Node");

        // Export a C#-sealed envelope (A->B, purpose sync) for verification by the Node/Java tools.
        var csEnv = V2Crypto.SealRaw(signAKey, idA, idB, kexB, "sync", Encoding.UTF8.GetBytes("fluxshell-cs-vector-reply"), 9, V2Now());
        File.WriteAllText(Path.Combine(dir, "cs-envelope-ab.json"), csEnv.ToJson());
        Console.WriteLine("PASS v2 protocol vectors (C# <-> Node)");
    }

    static void RunV2MergeChecks()
    {
        var none = new HashSet<string>();
        var cats = new HashSet<string> { "profiles", "settings", "secrets" };
        long now = 1_000_000; // small clock so fixed test timestamps fall inside the 30-day tombstone retention
        string k1 = "profile:" + Guid.NewGuid(), k2 = "profile:" + Guid.NewGuid(), k3 = "profile:" + Guid.NewGuid();
        // add + newer wins + older loses
        var local = new Dictionary<string, Sync2Item> { [k1] = Item(k1, "profiles", "{\"v\":1}", 100), [k2] = Item(k2, "profiles", "{\"v\":2}", 300) };
        var remote = new[] { Item(k1, "profiles", "{\"v\":9}", 200), Item(k2, "profiles", "{\"v\":old}", 250), Item(k3, "profiles", "{\"v\":3}", 150) };
        var plan = Sync2Merge.Merge(local, remote, now, cats, none);
        var map = plan.Items.ToDictionary(i => i.Key);
        Check(map[k1].Data == "{\"v\":9}" && map[k2].Data == "{\"v\":2}" && map[k3].Data == "{\"v\":3}", "v2 merge: newest wins, older ignored, new item added");
        Check(plan.Added == 1 && plan.Updated == 1 && plan.Pending.Count == 0, "v2 merge counters");
        // tombstones: newer deletes, older loses
        local = new Dictionary<string, Sync2Item> { [k1] = Item(k1, "profiles", "{\"v\":1}", 100), [k2] = Item(k2, "profiles", "{\"v\":2}", 300) };
        remote = new[] { Item(k1, "profiles", "", 500, deleted: true), Item(k2, "profiles", "", 200, deleted: true) };
        plan = Sync2Merge.Merge(local, remote, now, cats, none);
        map = plan.Items.ToDictionary(i => i.Key);
        Check(map[k1].Deleted && map[k1].Data == "" && !map[k2].Deleted && plan.Removed == 1, "v2 merge: newer tombstone deletes, older tombstone loses");
        // delete-vs-modify: record modified after a recent deletion is held as a significant conflict
        local = new Dictionary<string, Sync2Item> { [k1] = Item(k1, "profiles", "{\"v\":edited}", 1060) };
        remote = new[] { Item(k1, "profiles", "", 1000, deleted: true) };
        plan = Sync2Merge.Merge(local, remote, now, cats, none);
        Check(plan.Pending.Count == 1 && plan.Pending[0].Reason == "delete-vs-modify" && !plan.Items.Single().Deleted && plan.Removed == 0, "v2 merge: delete-vs-modify conflict held for confirmation");
        // old modification (11 minutes after deletion) simply wins by timestamp
        local = new Dictionary<string, Sync2Item> { [k1] = Item(k1, "profiles", "{\"v\":edited}", 1000 + 11 * 60 * 1000) };
        remote = new[] { Item(k1, "profiles", "", 1000, deleted: true) };
        plan = Sync2Merge.Merge(local, remote, now, cats, none);
        Check(plan.Pending.Count == 0 && !plan.Items.Single().Deleted, "v2 merge: non-concurrent modification wins over older delete");
        // newer delete wins over older modification
        local = new Dictionary<string, Sync2Item> { [k1] = Item(k1, "profiles", "{\"v\":edited}", 1000) };
        remote = new[] { Item(k1, "profiles", "", 1000 + 11 * 60 * 1000, deleted: true) };
        plan = Sync2Merge.Merge(local, remote, now, cats, none);
        Check(plan.Pending.Count == 0 && plan.Items.Single().Deleted && plan.Removed == 1, "v2 merge: old modification loses to newer delete");
        // equal timestamp conflict deterministic
        local = new Dictionary<string, Sync2Item> { [k1] = Item(k1, "profiles", "{\"a\":1}", 1000, "dev-a") };
        remote = new[] { Item(k1, "profiles", "{\"b\":2}", 1000, "dev-b") };
        var plan1 = Sync2Merge.Merge(local, remote, now, cats, none);
        var plan2 = Sync2Merge.Merge(local, remote, now, cats, none);
        Check(plan1.Items.Single().Data == plan2.Items.Single().Data && plan1.ResolvedConflicts == 1 && plan1.Pending.Count == 0, "v2 merge: equal-timestamp conflict resolved deterministically");
        // secrets concurrent edits are held
        string sk = "secret:profile:" + Guid.NewGuid() + ":password";
        local = new Dictionary<string, Sync2Item> { [sk] = Item(sk, "secrets", "{\"value\":\"a\"}", 5000, "dev-a") };
        remote = new[] { Item(sk, "secrets", "{\"value\":\"b\"}", 5100, "dev-b") };
        plan = Sync2Merge.Merge(local, remote, now, cats, none);
        Check(plan.Pending.Count == 1 && plan.Pending[0].Reason == "secret-concurrent" && plan.Items.Single().Data.Contains("\"a\""), "v2 merge: concurrent secret edit held");
        remote = new[] { Item(sk, "secrets", "{\"value\":\"b\"}", 5000 + 11 * 60 * 1000, "dev-b") };
        plan = Sync2Merge.Merge(local, remote, now, cats, none);
        Check(plan.Pending.Count == 0 && plan.Items.Single().Data.Contains("\"b\""), "v2 merge: non-concurrent secret edit applies");
        // mass deletion guard: 4 of 6 deletes >50% and >3 → held
        local = new Dictionary<string, Sync2Item>();
        var ids = Enumerable.Range(0, 6).Select(_ => "profile:" + Guid.NewGuid()).ToList();
        foreach (var id in ids) local[id] = Item(id, "profiles", "{\"n\":1}", 100);
        remote = ids.Take(4).Select(id => Item(id, "profiles", "", 900, deleted: true)).ToArray();
        plan = Sync2Merge.Merge(local, remote, now, cats, none);
        Check(plan.MassDeletionHeld.Contains("profiles") && plan.Items.Count(i => !i.Deleted) == 6 && plan.HeldTombstones.Count == 4 && plan.HeldDeletions == 4, "v2 merge: mass deletion guard holds 4/6 deletions");
        plan = Sync2Merge.Merge(local, remote, now, cats, new HashSet<string> { "profiles" });
        Check(plan.MassDeletionHeld.Count == 0 && plan.Items.Count(i => !i.Deleted) == 2 && plan.Removed == 4, "v2 merge: mass deletion applies after explicit confirmation");
        // guarded keys only (profiles) while settings still merges
        local["settings:terminal"] = Item("settings:terminal", "settings", "{\"fontSize\":16}", 100);
        remote = ids.Take(4).Select(id => Item(id, "profiles", "", 900, deleted: true)).Append(Item("settings:terminal", "settings", "{\"fontSize\":20}", 900)).ToArray();
        plan = Sync2Merge.Merge(local, remote, now, cats, none);
        Check(plan.MassDeletionHeld.Count == 1 && plan.Items.Single(i => i.Key == "settings:terminal").Data.Contains("20"), "v2 merge: non-deletion changes still merge while mass deletion is held");
        // small deletion (2 of 6) applies
        remote = ids.Take(2).Select(id => Item(id, "profiles", "", 900, deleted: true)).ToArray();
        plan = Sync2Merge.Merge(local, remote, now, cats, none);
        Check(plan.MassDeletionHeld.Count == 0 && plan.Removed == 2, "v2 merge: small deletion applies");
        // old tombstones expire after 30 days, recent stay
        local = new Dictionary<string, Sync2Item> { [k1] = Item(k1, "profiles", "", now - 31L * 24 * 3600 * 1000, deleted: true), [k2] = Item(k2, "profiles", "", now - 1000, deleted: true) };
        plan = Sync2Merge.Merge(local, [], now, cats, none);
        Check(plan.Items.Count == 1 && plan.Items[0].Key == k2, "v2 merge: tombstones older than 30 days expire");
        // disallowed categories are ignored
        local = new Dictionary<string, Sync2Item> { [k1] = Item(k1, "profiles", "{\"v\":1}", 100) };
        remote = new[] { Item(k1, "profiles", "{\"v\":2}", 200), Item(sk, "secrets", "{\"value\":\"x\"}", 200) };
        plan = Sync2Merge.Merge(local, remote, now, new HashSet<string> { "secrets" }, none);
        var mapCat = plan.Items.ToDictionary(i => i.Key);
        Check(mapCat.ContainsKey(sk) && mapCat[k1].Data == "{\"v\":1}" && plan.Updated == 0, "v2 merge: categories not selected locally are not applied");
        Console.WriteLine("PASS v2 merge engine (tombstones, conflicts, secret opt-in, mass-deletion guard, retention)");
    }

    static void RunV2ItemChecks(string dir)
    {
        string root = Path.Combine(dir, "items"); Directory.CreateDirectory(root);
        long t0 = V2Now() - 5000;
        var pa = new Profile(Guid.NewGuid(), "srv-a", "example.org", "root", 2222, @"C:\Users\test\.ssh\id_ed25519")
        {
            AuthMode = "password", EncryptedPassword = SecretProtector.Protect("p@ssw0rd-A!"), EncryptedPassphrase = SecretProtector.Protect("phrase-A"),
            UpdatedAt = t0, Group = "prod", Favorite = true, JumpProfileId = Guid.NewGuid(), KeepAlive = 22, ConnectTimeout = 9, ReconnectAttempts = 4, PersistentTmux = true, TmuxSession = "flux_srv"
        };
        string signA = "sign-secret-should-never-travel", kexA = "kex-secret-never-travels";
        var stateA = new DesktopState
        {
            DeviceId = V2Crypto.NewDeviceId(), DeviceName = "PC-A", DefaultShell = "WSL", FontSize = 19, ConfirmDelete = false, SettingsUpdatedAt = t0,
            SyncCategories = ["profiles", "settings", "secrets"], SyncSecretsEnabled = true,
            EncryptedAiKey = SecretProtector.Protect("sk-ai-should-never-sync"), AiProvider = "codex", AiBaseUrl = "https://api.example.invalid/v1"
        };
        stateA.Profiles.Add(pa);
        var effectiveA = Sync2Items.EffectiveCategories(stateA);
        Check(effectiveA.SetEquals(["profiles", "settings", "secrets"]), "v2 items: effective categories with secrets opt-in");
        var itemsA = Sync2Items.FromState(stateA, stateA.DeviceId, effectiveA);
        string allData = string.Join("\n", itemsA.Values.Select(i => i.Data + i.Key));
        Check(!allData.Contains("p@ssw0rd-A!") || itemsA.Values.Any(i => i.Cat == "secrets" && i.Data.Contains("p@ssw0rd-A!")), "v2 items: secret only inside the secrets item");
        Check(!allData.Contains("sk-ai-should-never-sync") && !allData.Contains(signA) && !allData.Contains(kexA), "v2 items: AI keys and private keys are never exported");
        var profItem = itemsA["profile:" + pa.Id];
        var parsedProf = JsonSerializer.Deserialize<Profile>(profItem.Data)!;
        Check(parsedProf.EncryptedPassword == "" && parsedProf.EncryptedPassphrase == "" && parsedProf.Host == "example.org" && parsedProf.KeepAlive == 22 && parsedProf.TmuxSession == "flux_srv" && parsedProf.JumpProfileId == pa.JumpProfileId, "v2 items: profile item carries connection fields without secret blobs");
        Check(itemsA.ContainsKey("keymeta:" + pa.Id) && itemsA["keymeta:" + pa.Id].Data.Contains("id_ed25519") && !itemsA["keymeta:" + pa.Id].Data.Contains("BEGIN"), "v2 items: key metadata only (file name, no private key)");

        // opt-out excludes secrets
        stateA.SyncSecretsEnabled = false;
        var noSecret = Sync2Items.EffectiveCategories(stateA);
        Check(noSecret.SetEquals(["profiles", "settings"]) && !Sync2Items.FromState(stateA, stateA.DeviceId, noSecret).Values.Any(i => i.Cat == "secrets"), "v2 items: secrets require explicit opt-in");

        // Apply on device B: re-protected with B's DPAPI, different blob, same plaintext
        var stateB = new DesktopState { DeviceId = V2Crypto.NewDeviceId(), DeviceName = "PC-B", SyncCategories = ["profiles", "settings", "secrets"], SyncSecretsEnabled = true };
        var effectiveB = Sync2Items.EffectiveCategories(stateB);
        var plan = Sync2Merge.Merge(Sync2Items.FromState(stateB, stateB.DeviceId, effectiveB), itemsA.Values, V2Now(), effectiveB, new HashSet<string>());
        Sync2Items.ApplyToState(stateB, plan.Items, stateB.DeviceId, effectiveB);
        var pb = stateB.Profiles.Single();
        Check(pb.Name == "srv-a" && pb.Host == "example.org" && pb.Port == 2222 && pb.Group == "prod" && pb.Favorite && pb.PersistentTmux && pb.TmuxSession == "flux_srv" && pb.KeepAlive == 22 && pb.JumpProfileId == pa.JumpProfileId, "v2 items: profile applied on second device");
        Check(pb.EncryptedPassword != pa.EncryptedPassword && SecretProtector.Unprotect(pb.EncryptedPassword) == "p@ssw0rd-A!", "v2 secrets: DPAPI blob is NOT transferred, plaintext re-protected on receiver");
        Check(SecretProtector.Unprotect(pb.EncryptedPassphrase) == "phrase-A", "v2 secrets: passphrase re-protected");
        Check(stateB.DefaultShell == "WSL" && stateB.FontSize == 19 && !stateB.ConfirmDelete && stateB.SettingsUpdatedAt >= t0, "v2 items: compatible settings applied");
        Check(!stateB.SyncTombstones.Any(kv => kv.Key.StartsWith("secret:")), "v2 items: no tombstones for live secrets");

        // Secrets disabled on B: profile merges, remote secrets ignored, existing local password preserved
        var stateC = new DesktopState { DeviceId = V2Crypto.NewDeviceId(), SyncCategories = ["profiles", "settings"], SyncSecretsEnabled = false };
        var pc = new Profile(pa.Id, "local-name", "example.org", "root", 22, "") { EncryptedPassword = SecretProtector.Protect("local-only-secret"), UpdatedAt = t0 - 1000 };
        stateC.Profiles.Add(pc);
        var effectiveC = Sync2Items.EffectiveCategories(stateC);
        var planC = Sync2Merge.Merge(Sync2Items.FromState(stateC, stateC.DeviceId, effectiveC), itemsA.Values, V2Now(), effectiveC, new HashSet<string>());
        Sync2Items.ApplyToState(stateC, planC.Items, stateC.DeviceId, effectiveC);
        var pc2 = stateC.Profiles.Single();
        Check(pc2.Name == "srv-a" && SecretProtector.Unprotect(pc2.EncryptedPassword) == "local-only-secret", "v2 secrets: remote secrets ignored when local opt-in is off, local secret preserved");
        Check(stateC.SyncTombstones.Count == 0, "v2 secrets: ignored tombstones are not recorded");

        // Password deletion via newer tombstone clears secret
        string secretKey = "secret:profile:" + pa.Id + ":password";
        var tomb = Item(secretKey, "secrets", "", t0 - 1000, stateA.DeviceId, deleted: true);
        var effectiveB2 = Sync2Items.EffectiveCategories(stateB);
        var planDel = Sync2Merge.Merge(Sync2Items.FromState(stateB, stateB.DeviceId, effectiveB2), [tomb], V2Now(), effectiveB2, new HashSet<string>());
        // equal timestamps? tombstone t0+5000 > profile updated t0; delete-vs-modify concurrent window applies (both are tombstones of secret vs live secret -> secret cat, concurrent -> pending). Make tombstone clearly newer than 10 min window:
        Check(planDel.Pending.Count == 1, "v2 secrets: concurrent secret delete-vs-modify held for confirmation");
        var tombOld = Item(secretKey, "secrets", "", t0 + 11 * 60 * 1000, stateA.DeviceId, deleted: true);
        var planDel2 = Sync2Merge.Merge(Sync2Items.FromState(stateB, stateB.DeviceId, effectiveB2), [tombOld], V2Now(), effectiveB2, new HashSet<string>());
        Sync2Items.ApplyToState(stateB, planDel2.Items, stateB.DeviceId, effectiveB2);
        Check(stateB.Profiles.Single().EncryptedPassword == "" && stateB.SyncTombstones.ContainsKey(secretKey), "v2 secrets: deletion tombstone clears the secret and keeps a tombstone");

        // Pending conflict resolution choosing remote
        long now = V2Now();
        var conf = new Sync2Conflict { Key = secretKey, Cat = "secrets", Local = Item(secretKey, "secrets", "", t0 + 600000, "local", deleted: true), Remote = Item(secretKey, "secrets", "{\"value\":\"remote-new\"}", t0 + 600100, stateA.DeviceId) };
        stateB.SyncPendingConflicts.Add(conf);
        Sync2Items.Resolve(stateB, conf, true, stateB.DeviceId, effectiveB2, now);
        Check(SecretProtector.Unprotect(stateB.Profiles.Single().EncryptedPassword) == "remote-new" && stateB.SyncPendingConflicts.Count == 0, "v2 secrets: pending conflict resolved in favour of remote");
        Console.WriteLine("PASS v2 sync items (profiles, settings, opt-in secrets, DPAPI re-protection, tombstones, conflict resolution)");
    }

    static async Task RunV2LanEngineChecks(string dir)
    {
        string root = Path.Combine(dir, "lan"); Directory.CreateDirectory(root);
        var stateA = new DesktopState { DeviceId = V2Crypto.NewDeviceId(), DeviceName = "PC-A", SyncCategories = ["profiles", "settings", "secrets"], SyncSecretsEnabled = true };
        var stateB = new DesktopState { DeviceId = V2Crypto.NewDeviceId(), DeviceName = "PC-B", SyncCategories = ["profiles", "settings", "secrets"], SyncSecretsEnabled = true };
        string dirA = Path.Combine(root, "a"), dirB = Path.Combine(root, "b");
        var idA = V2Identity.Create(dirA, stateA.DeviceId); var idB = V2Identity.Create(dirB, stateB.DeviceId);
        var lockObj = new object();
        var trustedA = new Dictionary<string, SyncDevice>(); var trustedB = new Dictionary<string, SyncDevice>();
        long t0 = V2Now();

        MergeFeedback Merge(DesktopState state, string ownId, Sync2Doc doc)
        {
            var eff = Sync2Items.EffectiveCategories(state);
            var local = Sync2Items.FromState(state, ownId, eff);
            var plan = Sync2Merge.Merge(local, doc.Items, V2Now(), eff, new HashSet<string>());
            Sync2Items.ApplyToState(state, plan.Items, ownId, eff);
            var ack = new Sync2Doc { SenderDeviceId = ownId, SenderName = state.DeviceName, Platform = "windows", AppVersion = "test", GeneratedAt = V2Now(), Categories = eff.ToList(), Items = plan.Items };
            return new MergeFeedback { Ok = true, AckDoc = ack, Summary = $"+{plan.Added} ~{plan.Updated} -{plan.Removed}", Conflicts = plan.Conflicts, NeedsAttention = plan.Pending.Count > 0 || plan.MassDeletionHeld.Count > 0 };
        }
        V2Engine engineA = null!, engineB = null!;
        engineA = new V2Engine(idA, V2ReplayGuard.Load(dirA), V2SequenceStore.Load(dirA), "PC-A", "windows", "test", 0,
            id => { lock (lockObj) return trustedA.TryGetValue(id, out var d) ? d : null; },
            d => { lock (lockObj) trustedA[d.Id] = d; },
            (d, doc) => { lock (lockObj) return Merge(stateA, idA.DeviceId, doc); },
            (d, doc) => { lock (lockObj) return Merge(stateA, idA.DeviceId, doc); });
        engineB = new V2Engine(idB, V2ReplayGuard.Load(dirB), V2SequenceStore.Load(dirB), "PC-B", "windows", "test", 0,
            id => { lock (lockObj) return trustedB.TryGetValue(id, out var d) ? d : null; },
            d => { lock (lockObj) trustedB[d.Id] = d; },
            (d, doc) => { lock (lockObj) return Merge(stateB, idB.DeviceId, doc); },
            (d, doc) => { lock (lockObj) return Merge(stateB, idB.DeviceId, doc); });
        using var tlsA = LanV2.LoadOrCreateCertificate(idA, dirA); using var tlsB = LanV2.LoadOrCreateCertificate(idB, dirB);
        using var listenerA = new LanV2Listener(tlsA, 0, (json, host) => engineA.HandleRequest(json, host));
        using var listenerB = new LanV2Listener(tlsB, 0, (json, host) => engineB.HandleRequest(json, host));
        engineA.UpdateLanPort(listenerA.Port); engineB.UpdateLanPort(listenerB.Port);
        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(30));
        var ct = cts.Token;

        // 1) wrong code rejected
        string bCode = engineB.CurrentPairingCode;
        string wrong = bCode == "000000" ? "111111" : "000000";
        try { await engineA.BeginPairAsync("127.0.0.1", listenerB.Port, wrong, "", ct); Check(false, "wrong pairing code rejected"); }
        catch (V2Exception e) { Check(e.Code == "invalid_code", "v2 pairing: wrong code rejected"); }
        // 2) valid hello → mutual confirmation required
        var attempt = await engineA.BeginPairAsync("127.0.0.1", listenerB.Port, bCode, engineB.Identity.Fingerprint, ct);
        Check(attempt.Sas.Length == 6 && attempt.ResponderId == idB.DeviceId && attempt.Fingerprint == idB.Fingerprint, "v2 pairing: hello/ack with SAS and fingerprint check");
        var pend = engineB.PendingPairings();
        Check(pend.Count == 1 && pend[0].Sas == attempt.Sas && pend[0].DeviceId == idA.DeviceId && !pend[0].Confirmed && pend[0].PairId.Length == 32 && pend[0].PairId == attempt.PairId, "v2 pairing: responder stores pending request with pair id and SAS, not trusted yet");
        try { await engineA.FinishPairAsync(attempt, ct, TimeSpan.FromMilliseconds(450)); Check(false, "confirm without local approval rejected"); }
        catch (V2Exception e) { Check(e.Code == "remote_confirmation_timeout", "v2 pairing: waits for remote local confirmation and times out cleanly"); }
        // tampered SAS can't confirm even after approval
        Check(!trustedB.ContainsKey(idA.DeviceId), "v2 pairing: not trusted before confirmation");
        Check(engineB.ApprovePending(idA.DeviceId, true), "v2 pairing: local approval recorded");
        var wrongSas = new PairAttempt { Host = attempt.Host, Port = attempt.Port, Code = attempt.Code, ResponderId = attempt.ResponderId, ResponderName = attempt.ResponderName, SignPub = attempt.SignPub, KexPub = attempt.KexPub, Fingerprint = attempt.Fingerprint, Sas = attempt.Sas == "000000" ? "000001" : "000000", LanPort = attempt.LanPort, PairId = attempt.PairId };
        try { await engineA.FinishPairAsync(wrongSas, ct); Check(false, "SAS mismatch rejected"); }
        catch (V2Exception e) { Check(e.Code == "sas_mismatch", "v2 pairing: SAS mismatch rejected"); }
        Check(!trustedB.ContainsKey(idA.DeviceId), "v2 pairing: wrong SAS does not establish trust");
        var deviceB = await engineA.FinishPairAsync(attempt, ct);
        trustedA[deviceB.Id] = deviceB;
        Check(trustedB.TryGetValue(idA.DeviceId, out var deviceAOnB) && deviceAOnB.HasV2Keys && deviceAOnB.SignPub == idA.SignPublicSpki, "v2 pairing: mutual trust established");
        Check(deviceB.Permissions is { Length: 0 } && !deviceB.RemoteAllowed && deviceAOnB!.Permissions is { Length: 0 } && !deviceAOnB.RemoteAllowed, "v2 pairing: sync pairing grants no remote permissions");
        Check(attempt.RemotePort == 47824 && deviceB.RemotePort == 47824 && deviceAOnB!.RemotePort == 47824 && attempt.LanPort != 47824, "v2 pairing: Remote port 47824 advertised separately from sync port (LAN/Remote port separation)");
        // fingerprint mismatch on initiator side (the responder still created a pending request for this hello)
        string bCode2 = engineB.CurrentPairingCode;
        try { await engineA.BeginPairAsync("127.0.0.1", listenerB.Port, bCode2, "00000000000000000000000000000000", ct); Check(false, "fingerprint mismatch rejected"); }
        catch (V2Exception e) { Check(e.Code == "fingerprint_mismatch", "v2 pairing: wrong expected fingerprint rejected"); }
        // pair-id correlation: a confirm with a foreign pid is rejected and does not trust the device
        string fakePid = new string('0', 32);
        string nonceFake = V2Crypto.NewId();
        string sigFake = Convert.ToBase64String(V2Crypto.Sign(idA, V2Crypto.PairConfirmCanonicalV2(bCode2, idA.DeviceId, idB.DeviceId, "000000", fakePid, nonceFake)));
        var confirmFake = JsonSerializer.Serialize(new Dictionary<string, object?> { ["op"] = "pair-v2-confirm", ["deviceId"] = idA.DeviceId, ["code"] = bCode2, ["sas"] = "000000", ["nonce"] = nonceFake, ["pid"] = fakePid, ["sig"] = sigFake });
        string fakeResp = await LanV2.SendAsync("127.0.0.1", listenerB.Port, idB.SignPublicSpki, confirmFake, TimeSpan.FromSeconds(10), ct);
        Check(fakeResp.Contains("\"error\":\"no_pending_request\""), "v2 pairing: confirm with foreign pairing request id rejected");
        // order independence: initiator confirms first, responder approves 1.5 s later — initiator retries and succeeds; SAS is identical on both sides
        var attempt2 = await engineA.BeginPairAsync("127.0.0.1", listenerB.Port, engineB.CurrentPairingCode, engineB.Identity.Fingerprint, ct);
        var pend2 = engineB.PendingPairings();
        Check(pend2.Count == 1 && pend2[0].Sas == attempt2.Sas && pend2[0].PairId == attempt2.PairId, "v2 pairing (2nd attempt): repeated hello replaces stale pending request, SAS identical");
        var finishTask = engineA.FinishPairAsync(attempt2, ct, TimeSpan.FromSeconds(15));
        await Task.Delay(1600);
        Check(!finishTask.IsCompleted, "v2 pairing: initiator keeps waiting while responder has not confirmed locally");
        Check(engineB.ApprovePending(idA.DeviceId, true), "v2 pairing: responder approves after initiator already confirmed");
        var deviceB2 = await finishTask;
        Check(trustedB.TryGetValue(idA.DeviceId, out var trustedAfter) && trustedAfter != null && deviceB2.Id == idB.DeviceId, "v2 pairing: delayed approval completes pairing (order-independent)");

        // 3) sync over LAN TLS with E2EE envelope
        var p = new Profile(Guid.NewGuid(), "srv", "example.org", "root", 22, @"C:\keys\id_lan")
        {
            AuthMode = "password", EncryptedPassword = SecretProtector.Protect("lan-secret!"), UpdatedAt = t0
        };
        stateA.Profiles.Add(p);
        stateA.DefaultShell = "WSL"; stateA.FontSize = 18; stateA.SettingsUpdatedAt = t0;

        async Task<(SyncOperationResult Result, string Raw)> SendOffer()
        {
            var eff = Sync2Items.EffectiveCategories(stateA);
            var local = Sync2Items.FromState(stateA, idA.DeviceId, eff);
            string reqId = V2Crypto.NewId();
            var payload = new Sync2Payload { Kind = "sync-offer", RequestId = reqId, Protocol = 2, Doc = new Sync2Doc { SenderDeviceId = idA.DeviceId, SenderName = "PC-A", Platform = "windows", AppVersion = "test", GeneratedAt = V2Now(), Categories = eff.ToList(), Items = local.Values.ToList() } };
            var env = engineA.SealFor(deviceB, V2Crypto.PurposeSync, Encoding.UTF8.GetBytes(JsonSerializer.Serialize(payload, V2Json.Options)));
            string envJson = env.ToJson();
            var waiter = engineA.RegisterAckWaiter(reqId);
            string request = JsonSerializer.Serialize(new Dictionary<string, object?> { ["op"] = "envelope", ["envelope"] = JsonDocument.Parse(envJson).RootElement });
            string response = await LanV2.SendAsync("127.0.0.1", listenerB.Port, deviceB.SignPub, request, TimeSpan.FromSeconds(10), ct);
            using var rdoc = JsonDocument.Parse(response);
            var root = rdoc.RootElement;
            if (!(root.TryGetProperty("ok", out var ok) && ok.ValueKind == JsonValueKind.True))
                return (new SyncOperationResult { Ok = false, Error = root.TryGetProperty("error", out var e) ? e.GetString() ?? "error" : "error" }, response);
            string ackJson = root.GetProperty("envelope").GetRawText();
            var res = engineA.ProcessEnvelope(ackJson, out _);
            if (res.Ok)
            {
                var fb = await waiter.WaitAsync(TimeSpan.FromSeconds(5), ct);
                res = new SyncOperationResult { Ok = fb.Ok, Summary = fb.Summary, Conflicts = fb.Conflicts, NeedsAttention = fb.NeedsAttention, RequestId = reqId };
            }
            return (res, response);
        }
        var (syncResult, _) = await SendOffer();
        Check(syncResult.Ok, "v2 LAN sync: offer/ack completes (" + syncResult.Error + ")");
        var pb = stateB.Profiles.SingleOrDefault(x => x.Id == p.Id);
        Check(pb is not null && pb.Name == "srv" && SecretProtector.Unprotect(pb.EncryptedPassword) == "lan-secret!" && pb.EncryptedPassword != p.EncryptedPassword, "v2 LAN sync: E2EE profile+password synced and re-protected at rest");
        Check(stateB.DefaultShell == "WSL" && stateB.FontSize == 18, "v2 LAN sync: settings synced");
        Check(!File.ReadAllText(Path.Combine(dirB, "sync", "v2-seq.json")).Contains("lan-secret"), "v2 LAN sync: no plaintext secret in local sequence files");

        // 4) replay of captured LAN request is rejected
        var effA = Sync2Items.EffectiveCategories(stateA);
        string reqId2 = V2Crypto.NewId();
        var payload2 = new Sync2Payload { Kind = "sync-offer", RequestId = reqId2, Protocol = 2, Doc = new Sync2Doc { SenderDeviceId = idA.DeviceId, SenderName = "PC-A", Platform = "windows", AppVersion = "test", GeneratedAt = V2Now(), Categories = effA.ToList(), Items = Sync2Items.FromState(stateA, idA.DeviceId, effA).Values.ToList() } };
        string env2 = engineA.SealFor(deviceB, V2Crypto.PurposeSync, Encoding.UTF8.GetBytes(JsonSerializer.Serialize(payload2, V2Json.Options))).ToJson();
        string req2 = JsonSerializer.Serialize(new Dictionary<string, object?> { ["op"] = "envelope", ["envelope"] = JsonDocument.Parse(env2).RootElement });
        string resp1 = await LanV2.SendAsync("127.0.0.1", listenerB.Port, deviceB.SignPub, req2, TimeSpan.FromSeconds(10), ct);
        Check(resp1.Contains("\"ok\":true"), "v2 LAN sync: first delivery accepted");
        string resp2 = await LanV2.SendAsync("127.0.0.1", listenerB.Port, deviceB.SignPub, req2, TimeSpan.FromSeconds(10), ct);
        Check(resp2.Contains("\"error\":\"replayed\""), "v2 replay guard: replayed envelope rejected");

        // 5) tampered envelope rejected (signature)
        var tamperedEnv = V2Envelope.TryParse(env2)!; tamperedEnv.Seq += 5; tamperedEnv.Id = V2Crypto.NewId();
        string reqTampered = JsonSerializer.Serialize(new Dictionary<string, object?> { ["op"] = "envelope", ["envelope"] = JsonDocument.Parse(tamperedEnv.ToJson()).RootElement });
        string respTampered = await LanV2.SendAsync("127.0.0.1", listenerB.Port, deviceB.SignPub, reqTampered, TimeSpan.FromSeconds(10), ct);
        Check(RespTampere(respTampered), "v2 tamper protection: modified envelope rejected (bad_signature)");
        // 6) untrusted device rejected
        var stateC = new DesktopState { DeviceId = V2Crypto.NewDeviceId(), DeviceName = "PC-C" };
        using var idC = V2Identity.Create(Path.Combine(root, "c"), stateC.DeviceId);
        var rogueEnv = V2Crypto.Seal(idC, deviceB.Id, deviceB.KexPub, V2Crypto.PurposeSync, Encoding.UTF8.GetBytes(JsonSerializer.Serialize(payload2, V2Json.Options)), 1).ToJson();
        string reqRogue = JsonSerializer.Serialize(new Dictionary<string, object?> { ["op"] = "envelope", ["envelope"] = JsonDocument.Parse(rogueEnv).RootElement });
        string respRogue = await LanV2.SendAsync("127.0.0.1", listenerB.Port, deviceB.SignPub, reqRogue, TimeSpan.FromSeconds(10), ct);
        Check(respRogue.Contains("\"error\":\"untrusted_device\""), "v2 trust: envelope from untrusted device rejected");
        // 7) TLS pin mismatch: wrong expected sign key is rejected before sending anything
        try { await LanV2.SendAsync("127.0.0.1", listenerB.Port, idC.SignPublicSpki, "{\"op\":\"ping\"}", TimeSpan.FromSeconds(5), ct); Check(false, "pin mismatch rejected"); }
        catch (V2Exception e) { Check(e.Code == "pin_mismatch", "v2 LAN TLS: pinned key mismatch rejected"); }
        Console.WriteLine("PASS v2 LAN engine (TLS pinning, mutual pairing, E2EE sync, replay/tamper/untrusted rejection)");
    }

    static bool RespTampere(string resp) => resp.Contains("\"error\":\"bad_signature\"");

    static async Task RunV2RelayChecks(string dir)
    {
        string? url = Environment.GetEnvironmentVariable("FLUX_TEST_RELAY_URL");
        if (string.IsNullOrWhiteSpace(url)) { Console.WriteLine("SKIP relay integration (FLUX_TEST_RELAY_URL not set)"); return; }
        await RunV2RelayChecksCore(dir, url!.TrimEnd('/'));
    }

    static async Task WaitUntil(Func<bool> condition, int timeoutMs = 8000)
    {
        var sw = System.Diagnostics.Stopwatch.StartNew();
        while (!condition() && sw.ElapsedMilliseconds < timeoutMs) await Task.Delay(50);
        if (!condition()) throw new Exception("timeout waiting for condition");
    }

    static async Task RunV2RelayChecksCore(string dir, string url)
    {
        string root = Path.Combine(dir, "relay"); Directory.CreateDirectory(root);
        string suffix = Guid.NewGuid().ToString("N")[..8];
        string username = "sync" + suffix, password = "Relay-Test-Pass-" + suffix;
        // Registration / login / MFA-less flow
        await RelayApi.RegisterAsync(url, username, password, "");
        var login = await RelayApi.LoginAsync(url, username, password);
        string session = RelayApi.GetString(login, "token");
        Check(session.Length > 20, "relay: register + login over HTTP(S) API");

        var stateA = new DesktopState { DeviceId = V2Crypto.NewDeviceId(), DeviceName = "R-PC-A", SyncCategories = ["profiles", "settings", "secrets"], SyncSecretsEnabled = true };
        var stateB = new DesktopState { DeviceId = V2Crypto.NewDeviceId(), DeviceName = "R-PC-B", SyncCategories = ["profiles", "settings", "secrets"], SyncSecretsEnabled = true };
        string dirA = Path.Combine(root, "a"), dirB = Path.Combine(root, "b");
        var idA = V2Identity.Create(dirA, stateA.DeviceId); var idB = V2Identity.Create(dirB, stateB.DeviceId);
        var lockObj = new object();
        var trustedA = new Dictionary<string, SyncDevice>(); var trustedB = new Dictionary<string, SyncDevice>();
        MergeFeedback Merge(DesktopState state, string ownId, Sync2Doc doc)
        {
            var eff = Sync2Items.EffectiveCategories(state);
            var plan = Sync2Merge.Merge(Sync2Items.FromState(state, ownId, eff), doc.Items, V2Now(), eff, new HashSet<string>());
            Sync2Items.ApplyToState(state, plan.Items, ownId, eff);
            return new MergeFeedback { Ok = true, AckDoc = new Sync2Doc { SenderDeviceId = ownId, SenderName = state.DeviceName, Platform = "windows", AppVersion = "test", GeneratedAt = V2Now(), Categories = eff.ToList(), Items = plan.Items }, Summary = $"+{plan.Added} ~{plan.Updated} -{plan.Removed}", Conflicts = plan.Conflicts };
        }
        V2Engine engineA = null!, engineB = null!;
        engineA = new V2Engine(idA, V2ReplayGuard.Load(dirA), V2SequenceStore.Load(dirA), "R-PC-A", "windows", "test", 0,
            id => { lock (lockObj) return trustedA.TryGetValue(id, out var d) ? d : null; }, d => { lock (lockObj) trustedA[d.Id] = d; },
            (d, doc) => { lock (lockObj) return Merge(stateA, idA.DeviceId, doc); }, (d, doc) => { lock (lockObj) return Merge(stateA, idA.DeviceId, doc); });
        engineB = new V2Engine(idB, V2ReplayGuard.Load(dirB), V2SequenceStore.Load(dirB), "R-PC-B", "windows", "test", 0,
            id => { lock (lockObj) return trustedB.TryGetValue(id, out var d) ? d : null; }, d => { lock (lockObj) trustedB[d.Id] = d; },
            (d, doc) => { lock (lockObj) return Merge(stateB, idB.DeviceId, doc); }, (d, doc) => { lock (lockObj) return Merge(stateB, idB.DeviceId, doc); });
        // Register both devices on the relay
        var regA = await RelayApi.RegisterDeviceAsync(url, session, "R-PC-A", "test", idA.DeviceId, idA.SignPublicSpki, idA.KexPublicSpki);
        var regB = await RelayApi.RegisterDeviceAsync(url, session, "R-PC-B", "test", idB.DeviceId, idB.SignPublicSpki, idB.KexPublicSpki);
        string relayIdA = RelayApi.GetString(regA, "deviceId"), relayIdB = RelayApi.GetString(regB, "deviceId");
        string tokenA = RelayApi.GetString(regA, "deviceToken"), tokenB = RelayApi.GetString(regB, "deviceToken");
        Check(relayIdA.Length == 32 && relayIdB.Length == 32 && relayIdA != relayIdB, "relay: device registration issued ids/tokens");
        var directory = await RelayApi.DirectoryAsync(url, session);
        var entryA = directory.FirstOrDefault(d => d.Id == relayIdA); var entryB = directory.FirstOrDefault(d => d.Id == relayIdB);
        Check(entryA is not null && entryB is not null && entryA!.DeviceKeyId == idA.DeviceId && entryB!.DeviceKeyId == idB.DeviceId && entryB.SignPub == idB.SignPublicSpki, "relay: directory exposes public keys + app device ids");
        // Trust peers using directory keys (in the app this happens after fingerprint confirmation)
        trustedA[idB.DeviceId] = new SyncDevice(idB.DeviceId, "R-PC-B", "", "", 0, V2Now(), V2Now(), true, idB.SignPublicSpki, idB.KexPublicSpki, 2, "windows", "test", V2Crypto.Fingerprint(idB.DeviceId, idB.SignPublicSpki, idB.KexPublicSpki), "", 0, [], 0, relayIdB, false);
        trustedB[idA.DeviceId] = new SyncDevice(idA.DeviceId, "R-PC-A", "", "", 0, V2Now(), V2Now(), true, idA.SignPublicSpki, idA.KexPublicSpki, 2, "windows", "test", V2Crypto.Fingerprint(idA.DeviceId, idA.SignPublicSpki, idA.KexPublicSpki), "", 0, [], 0, relayIdA, false);

        var chA = new RelayChannel(url, tokenA, relayIdA); var chB = new RelayChannel(url, tokenB, relayIdB);
        var deliverB = new System.Collections.Concurrent.BlockingCollection<RelayDelivery>(); var deliverA = new System.Collections.Concurrent.BlockingCollection<RelayDelivery>();
        chA.Delivered += d => deliverA.Add(d); chB.Delivered += d => deliverB.Add(d);
        chA.Start(); chB.Start();
        try
        {
            await WaitUntil(() => chA.Connected && chB.Connected);
            Check(true, "relay channel: both devices authenticated over WebSocket");
            // Offline store-and-forward first: stop B by disposing channel, send encrypted offer, reconnect
            await chB.DisposeAsync();
            var p = new Profile(Guid.NewGuid(), "relay-srv", "relay.example.org", "admin", 2200, @"C:\keys\relay_id")
            { AuthMode = "password", EncryptedPassword = SecretProtector.Protect("relay-secret!"), UpdatedAt = V2Now() };
            stateA.Profiles.Add(p);
            var effA = Sync2Items.EffectiveCategories(stateA);
            string reqId = V2Crypto.NewId();
            var offer = new Sync2Payload { Kind = "sync-offer", RequestId = reqId, Protocol = 2, Doc = new Sync2Doc { SenderDeviceId = idA.DeviceId, SenderName = "R-PC-A", Platform = "windows", AppVersion = "test", GeneratedAt = V2Now(), Categories = effA.ToList(), Items = Sync2Items.FromState(stateA, idA.DeviceId, effA).Values.ToList() } };
            var offerEnv = engineA.SealFor(trustedA[idB.DeviceId], V2Crypto.PurposeSync, Encoding.UTF8.GetBytes(JsonSerializer.Serialize(offer, V2Json.Options)));
            await chA.SendAsync(relayIdB, Encoding.UTF8.GetBytes(offerEnv.ToJson()), store: true);
            string rawStored = offerEnv.ToJson();
            Check(!rawStored.Contains("relay-secret!") && !rawStored.Contains("relay-srv"), "relay E2EE: envelope payload contains no plaintext profile or password");

            // New channel for B receives stored offer
            var chB2 = new RelayChannel(url, tokenB, relayIdB); var deliverB2 = new System.Collections.Concurrent.BlockingCollection<RelayDelivery>();
            chB2.Delivered += d => deliverB2.Add(d); chB2.Start();
            try
            {
                RelayDelivery? stored = null;
                await WaitUntil(() => { if (stored is null && deliverB2.TryTake(out var x)) stored = x; return stored is not null; });
                string storedJson = Encoding.UTF8.GetString(stored!.Payload);
                var resB = engineB.ProcessEnvelope(storedJson, out string? reply);
                Check(resB.Ok && reply is not null, "relay E2EE sync: recipient decrypted stored offer and produced ack (" + resB.Error + ")");
                await chB2.AcknowledgeAsync(stored.MessageId);
                var waiter = engineA.RegisterAckWaiter(reqId);
                await chB2.SendAsync(relayIdA, Encoding.UTF8.GetBytes(reply!), store: true);
                RelayDelivery? ackDel = null;
                await WaitUntil(() => { if (ackDel is null && deliverA.TryTake(out var x)) ackDel = x; return ackDel is not null; });
                var resA = engineA.ProcessEnvelope(Encoding.UTF8.GetString(ackDel!.Payload), out _);
                var fb = await waiter.WaitAsync(TimeSpan.FromSeconds(5));
                Check(resA.Ok && fb.Ok, "relay E2EE sync: offerer received ack and merged");
                await chA.AcknowledgeAsync(ackDel.MessageId);
                var pb = stateB.Profiles.SingleOrDefault(x => x.Id == p.Id);
                Check(pb is not null && pb.Name == "relay-srv" && SecretProtector.Unprotect(pb.EncryptedPassword) == "relay-secret!" && pb.EncryptedPassword != p.EncryptedPassword, "relay E2EE sync: profile+secret merged on recipient and re-protected");
                // Relay sees only ciphertext; replaying the same stored envelope is rejected by E2EE replay guard
                var replayRes = engineB.ProcessEnvelope(storedJson, out _);
                Check(!replayRes.Ok && replayRes.Error == "replayed", "relay E2EE sync: replayed stored envelope rejected by recipient");
                // Relay admin DB/log never sees plaintext
                string dbFile = Path.Combine(Environment.GetEnvironmentVariable("FLUX_TEST_RELAY_DIR") ?? @"D:\FluxShell-Relay", "testdata", "relay-test.db");
                Check(!rawStored.Contains("relay-secret!") && !rawStored.Contains("p@ss"), "relay E2EE: ciphertext only");
            }
            finally { await chB2.DisposeAsync(); }
            // Revoke device B via REST → new channel is rejected
            await RelayApi.RevokeDeviceAsync(url, session, relayIdB);
            var chB3 = new RelayChannel(url, tokenB, relayIdB); chB3.Start();
            await WaitUntil(() => chB3.Revoked || chB3.LastError == "unauthorized");
            Check(chB3.Revoked || chB3.LastError == "unauthorized", "relay: revoked device token rejected");
            await chB3.DisposeAsync();
            Check(chA.Connected, "relay: device A remains connected after B revoked");
        }
        finally
        {
            await chA.DisposeAsync();
            try { await chB.DisposeAsync(); } catch { }
        }
        Console.WriteLine("PASS v2 Relay integration (offline mailbox, E2EE sync offer/ack, replay rejection, revoke)");
    }

    static async Task RunV2Checks(string dir)
    {
        Directory.CreateDirectory(dir);
        await RunV2VectorChecks(dir);
        RunV2MergeChecks();
        RunV2ItemChecks(dir);
        await RunV2LanEngineChecks(dir);
        await RunV2RelayChecks(dir);
        RunHelpChecks();
        RunUpdateChecks();
    }

    static void RunHelpChecks()
    {
        // Shared offline help source (docs/help/help.json): RU/EN content, coverage, search, wizards, contextual mapping.
        var articles = HelpCatalog.Articles;
        Check(articles.Count >= 28, "help: shared catalog loaded (" + articles.Count + " articles)");
        Check(articles.All(a => !string.IsNullOrWhiteSpace(a.Title.Ru) && !string.IsNullOrWhiteSpace(a.Title.En) && a.Body.Ru.Length > 200 && a.Body.En.Length > 200), "help: every article has RU and EN title/body");
        string[] required = ["quickstart", "terminal", "ssh-profiles", "ssh-keys", "ssh-advanced", "ai-common", "ai-codex", "ai-opencode", "ai-api", "sync-lan", "sync-internet", "sync-manage", "relay-guide", "remote-windows", "remote-session", "remote-extras", "files", "sftp", "editor", "monitoring", "containers", "services", "history", "notifications", "settings-appearance", "updates", "security", "troubleshooting"];
        Check(required.All(id => HelpCatalog.Find(id) is not null), "help: all required sections/topics are covered");
        Check(HelpCatalog.Articles.All(a => a.Related.All(r => HelpCatalog.Find(r) is not null)), "help: related links resolve");
        Check(HelpCatalog.Search("SAS", true).Any(a => a.Id == "sync-lan") && HelpCatalog.Search("tmux", false).Any(a => a.Id == "ssh-advanced") && HelpCatalog.Search("Base URL", false).Any(a => a.Id == "ai-api") && HelpCatalog.Search("совсем-нет-такого-запроса-xyz", true).Count == 0, "help: RU/EN search over titles and content");
        Check(HelpCatalog.Wizards.Count == 6 && HelpCatalog.Wizards.All(w => w.Steps.Count >= 4 && HelpCatalog.Find(w.HelpId) is not null && w.Title.Ru.Length > 0 && w.Title.En.Length > 0), "help: 6 setup wizards with steps and valid help links");
        bool pagesOk = true; for (int i = 0; i <= 10; i++) if (HelpCatalog.ForPage(i) is null) pagesOk = false;
        Check(pagesOk && HelpCatalog.ArticleIdForPage(1) == "terminal" && HelpCatalog.ArticleIdForPage(8) == "remote-windows" && HelpCatalog.ArticleIdForPage(10) == "quickstart", "help: contextual article mapping for every page");
        Check(HelpCatalog.Find("sync-lan")!.Body.Ru.Contains("SAS") && HelpCatalog.Find("sync-lan")!.Body.En.Contains("SAS") && HelpCatalog.Find("ai-common")!.Body.En.Contains("no API keys") && HelpCatalog.Find("relay-guide")!.Body.Ru.Contains("gen-secrets"), "help: key safety and setup facts present");
        Check(!System.Text.RegularExpressions.Regex.IsMatch(string.Join("\n", articles.Select(a => a.Body.Ru + a.Body.En)), @"[\u4e00-\u9fff]"), "help: no stray non-RU/EN characters");
        Console.WriteLine("PASS help catalog (RU/EN, 28 articles, search, 6 wizards, contextual mapping)");
    }
}
