import Foundation
import Testing
@testable import BatterySyncMacCore

@Suite struct LoginAgentTests {
    let exe = "/Applications/battery-sync for Mac.app/Contents/MacOS/BatterySyncMac"

    @Test func plistStartsThisAppInTheBackgroundAtLogin() throws {
        let data = try LoginAgent.plistData(executable: exe, bundleId: "com.example.app")
        let p = try #require(try PropertyListSerialization.propertyList(from: data, format: nil) as? [String: Any])
        #expect(p["Label"] as? String == "com.rehansyed.batterysync.mac.login")
        #expect(p["ProgramArguments"] as? [String] == [exe, "--background"])
        #expect(p["RunAtLoad"] as? Bool == true)
        #expect((p["KeepAlive"] as? [String: Bool]) == ["SuccessfulExit": false])  // restart after a crash, not after Quit
        #expect(p["LimitLoadToSessionType"] as? String == "Aqua")
        #expect(p["AssociatedBundleIdentifiers"] as? [String] == ["com.example.app"])
        // A plain plist: no BundleProgram, so launchd has no code requirement that pins one build.
        #expect(p["BundleProgram"] == nil)
        #expect(LoginAgent.executable(inPlist: data) == exe)
        #expect(LoginAgent.executable(inPlist: nil) == nil)
        #expect(LoginAgent.plistURL(home: URL(fileURLWithPath: "/Users/test")).path == "/Users/test/Library/LaunchAgents/com.rehansyed.batterysync.mac.login.plist")
    }

    /// `launchctl print` output as seen for the SMAppService agent after an update, trimmed.
    let spawnFailed = """
    gui/501/com.rehansyed.batterysync.mac.agent = {
    \tactive count = 0
    \tstate = spawn scheduled
    \tprogram identifier = Contents/MacOS/BatterySyncMac (mode: 2)
    \truns = 3
    \tlast exit code = 78: EX_CONFIG
    \tjob state = spawn failed
    \tendpoints = {
    \t\tstate = active
    \t}
    }
    """

    @Test func launchdJobStates() {
        #expect(LoginAgent.parse(launchctlPrint: spawnFailed) == .spawnFailed(lastExit: 78))
        #expect(LoginAgent.parse(launchctlPrint: "\tstate = running\n\tpid = 4242\n\truns = 1\n") == .running(pid: 4242))
        #expect(LoginAgent.parse(launchctlPrint: "\tstate = not running\n\truns = 2\n\tlast exit code = 0\n") == .idle(lastExit: 0))
        #expect(LoginAgent.parse(launchctlPrint: "\tstate = not running\n\truns = 0\n") == .idle(lastExit: nil))
        #expect(LoginAgent.parse(launchctlPrint: "Bad request.\nCould not find service \"x\" in domain for user gui: 501\n") == .notLoaded)
        #expect(LoginAgent.parse(launchctlPrint: "") == .notLoaded)
    }

    @Test func neverOnForAJobThatCannotStart() {
        #expect(LoginAgent.status(plistExecutable: exe, currentExecutable: exe, job: .running(pid: 1)) == .on)
        #expect(LoginAgent.status(plistExecutable: exe, currentExecutable: exe, job: .idle(lastExit: 0)) == .on)
        #expect(LoginAgent.status(plistExecutable: nil, currentExecutable: exe, job: .notLoaded) == .off)
        if case .broken(let why) = LoginAgent.status(plistExecutable: exe, currentExecutable: exe, job: .spawnFailed(lastExit: 78)) {
            #expect(why.contains("exit 78"))
        } else { Issue.record("a job that cannot spawn must not be on") }
        if case .broken = LoginAgent.status(plistExecutable: exe, currentExecutable: exe, job: .notLoaded) {} else { Issue.record("not loaded is not on") }
        if case .broken(let why) = LoginAgent.status(plistExecutable: "/Users/test/old/BatterySyncMac", currentExecutable: exe, job: .idle(lastExit: 0)) {
            #expect(why.contains("another copy"))
        } else { Issue.record("a plist for another copy is not on") }
        if case .broken = LoginAgent.status(plistExecutable: nil, currentExecutable: exe, job: .idle(lastExit: 0)) {} else { Issue.record("a loaded job without its file is not on") }
    }

    @Test func migrationFromTheSMAppServiceAgent() {
        // Was on through SMAppService: unregister it and install the plain agent.
        #expect(LoginAgent.migration(oldRegistered: true, plistExists: false, firstLaunch: false) == .init(unregisterOld: true, install: true))
        // Already migrated: only make sure the old one is gone.
        #expect(LoginAgent.migration(oldRegistered: true, plistExists: true, firstLaunch: false) == .init(unregisterOld: true, install: false))
        // The user had turned it off: stays off.
        #expect(LoginAgent.migration(oldRegistered: false, plistExists: false, firstLaunch: false) == .init(unregisterOld: false, install: false))
        // First launch ever: on, as before.
        #expect(LoginAgent.migration(oldRegistered: false, plistExists: false, firstLaunch: true) == .init(unregisterOld: false, install: true))
        #expect(LoginAgent.migration(oldRegistered: false, plistExists: true, firstLaunch: false) == .init(unregisterOld: false, install: false))
    }

    @Test func theJobsOwnProcessIsRecognised() {
        #expect(LoginAgent.isOwnJob(environment: ["XPC_SERVICE_NAME": "com.rehansyed.batterysync.mac.login"]))
        #expect(!LoginAgent.isOwnJob(environment: ["XPC_SERVICE_NAME": "application.com.rehansyed.batterysync.mac.1.2"]))
        #expect(!LoginAgent.isOwnJob(environment: [:]))
    }

    @Test func statusLineReadsLikeWords() {
        #expect(LoginAgent.describe(.idle(lastExit: 0)) == "idle (last exit 0)")
        #expect(LoginAgent.describe(.idle(lastExit: nil)) == "idle (not run yet)")
        #expect(LoginAgent.describe(.running(pid: 4242)) == "running (pid 4242)")
        #expect(LoginAgent.describe(.spawnFailed(lastExit: 78)) == "cannot start (exit 78)")
        #expect(LoginAgent.describe(.spawnFailed(lastExit: nil)) == "cannot start")
        #expect(LoginAgent.describe(.notLoaded) == "not loaded")
    }
}
