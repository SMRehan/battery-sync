import Foundation

// Open at login (docs/mac-companion.md, "The Mac app"): a plain per-user launch agent, ~/Library/LaunchAgents/<label>.plist, with
// the app's absolute executable path and --background.
//
// Why not SMAppService.agent (0.1.7 to 0.1.10): registering it records a launch requirement that, for this teamless self-signed
// app, pins the registering build's code hash. After an update launchd refuses the new build ("spawn failed", exit 78
// EX_CONFIG, "needs LWCR update"), and unregistering and registering again does not clear it. A plain plist has no
// BundleProgram and no such requirement, so every build starts (the K6 helper on the same Macs works this way).

public enum LoginAgent {
    /// Not the old SMAppService label, so the plain job never collides with a registration that is still being removed.
    public static let label = "com.rehansyed.batterysync.mac.login"
    /// The SMAppService agent of 0.1.7 to 0.1.10, unregistered once by the migration.
    public static let oldAgentPlistName = "com.rehansyed.batterysync.mac.agent.plist"

    public static func plistURL(home: URL = FileManager.default.homeDirectoryForCurrentUser) -> URL {
        home.appendingPathComponent("Library/LaunchAgents/\(label).plist")
    }

    /// The agent: starts the app with --background at login in the GUI session, restarts it after a crash but not after Quit
    /// (a clean exit), as the SMAppService agent did. AssociatedBundleIdentifiers makes Login Items show the app by name.
    public static func plist(executable: String, bundleId: String) -> [String: Any] {
        [
            "Label": label,
            "ProgramArguments": [executable, "--background"],
            "RunAtLoad": true,
            "KeepAlive": ["SuccessfulExit": false],
            "LimitLoadToSessionType": "Aqua",
            "ProcessType": "Interactive",
            "AssociatedBundleIdentifiers": [bundleId],
        ]
    }

    public static func plistData(executable: String, bundleId: String) throws -> Data {
        try PropertyListSerialization.data(fromPropertyList: plist(executable: executable, bundleId: bundleId), format: .xml, options: 0)
    }

    /// The executable a written plist starts; nil when the file is missing or not ours.
    public static func executable(inPlist data: Data?) -> String? {
        guard let data, let p = try? PropertyListSerialization.propertyList(from: data, format: nil) as? [String: Any],
              p["Label"] as? String == label, let args = p["ProgramArguments"] as? [String] else { return nil }
        return args.first
    }

    // MARK: launchd's view of the job

    public enum JobState: Equatable, Sendable {
        /// launchd has no job with the label (the plist is not loaded).
        case notLoaded
        case running(pid: Int)
        /// Loaded and not running; `lastExit` nil before its first run.
        case idle(lastExit: Int?)
        /// launchd could not start it (the 0.1.10 failure was exit 78, "spawn failed").
        case spawnFailed(lastExit: Int?)
    }

    /// Reads `launchctl print gui/<uid>/<label>` output (empty or an error message when the job is not loaded).
    public static func parse(launchctlPrint text: String) -> JobState {
        guard text.contains("state =") || text.contains("job state =") else { return .notLoaded }
        func value(_ key: String) -> String? {
            for line in text.split(separator: "\n") {
                let t = line.trimmingCharacters(in: .whitespaces)
                if t.hasPrefix(key + " = ") { return String(t.dropFirst(key.count + 3)) }
            }
            return nil
        }
        let lastExit = value("last exit code").flatMap { Int($0.split(separator: ":").first.map(String.init)?.trimmingCharacters(in: .whitespaces) ?? "") }
        if let pid = value("pid").flatMap(Int.init), value("state") == "running" { return .running(pid: pid) }
        if value("job state") == "spawn failed" || value("state") == "spawn scheduled" && (lastExit ?? 0) != 0 {
            return .spawnFailed(lastExit: lastExit)
        }
        return .idle(lastExit: lastExit)
    }

    /// One short line for `--status`: "idle (last exit 0)", "running (pid 123)", "cannot start (exit 78)", "not loaded".
    public static func describe(_ job: JobState) -> String {
        switch job {
        case .notLoaded: return "not loaded"
        case .running(let pid): return "running (pid \(pid))"
        case .idle(let code): return code.map { "idle (last exit \($0))" } ?? "idle (not run yet)"
        case .spawnFailed(let code): return "cannot start" + (code.map { " (exit \($0))" } ?? "")
        }
    }

    // MARK: What "Open at login" shows

    public enum Status: Equatable, Sendable {
        case on
        case off
        /// The switch is on but the app would not start at login: the reason, in words.
        case broken(String)
    }

    /// From the plist file and launchd's job. It never says on for a job launchd cannot start, nor for a plist that starts
    /// another copy of the app.
    public static func status(plistExecutable: String?, currentExecutable: String, job: JobState) -> Status {
        guard let exe = plistExecutable else {
            if case .notLoaded = job { return .off }
            return .broken("its file is missing; turn it off and on")
        }
        if exe != currentExecutable { return .broken("it starts another copy of the app (\(exe)); turn it off and on") }
        switch job {
        case .notLoaded: return .broken("launchd has not loaded it; turn it off and on")
        case .spawnFailed(let code): return .broken("launchd cannot start it" + (code.map { " (exit \($0))" } ?? "") + "; turn it off and on")
        case .running, .idle: return .on
        }
    }

    // MARK: Migration from the SMAppService agent (once)

    public struct Migration: Equatable, Sendable {
        /// Unregister the SMAppService agent of 0.1.7 to 0.1.10.
        public var unregisterOld: Bool
        /// Write and load the plain plist.
        public var install: Bool
    }

    /// - Parameters:
    ///   - oldRegistered: the SMAppService agent is registered (enabled, or waiting for approval).
    ///   - plistExists: the plain plist is already there.
    ///   - firstLaunch: the app never set up its login item (it turns it on once, as before).
    public static func migration(oldRegistered: Bool, plistExists: Bool, firstLaunch: Bool) -> Migration {
        Migration(unregisterOld: oldRegistered, install: !plistExists && (oldRegistered || firstLaunch))
    }

    /// launchd names a job's process with XPC_SERVICE_NAME = its label.
    public static func isOwnJob(environment: [String: String] = ProcessInfo.processInfo.environment) -> Bool {
        environment["XPC_SERVICE_NAME"] == label
    }
}
