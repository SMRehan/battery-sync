import Foundation
import Testing
@testable import BatterySyncMacCore

@Suite struct LoginAgentRepairTests {
    let a = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    let b = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

    @Test func anotherBuildFindingTheAgentOnRegistersItAgain() {
        #expect(LoginAgentRepair.decide(wanted: true, registeredBuild: a, currentBuild: b, isAgentJob: false) == .reregister)
        // Builds before this check stored nothing: registered again once.
        #expect(LoginAgentRepair.decide(wanted: true, registeredBuild: nil, currentBuild: b, isAgentJob: false) == .reregister)
        #expect(LoginAgentRepair.isStale(wanted: true, registeredBuild: a, currentBuild: b))
    }

    @Test func nothingToDo() {
        #expect(LoginAgentRepair.decide(wanted: true, registeredBuild: b, currentBuild: b, isAgentJob: false) == .none)
        // Off is the user's choice: never turned back on.
        #expect(LoginAgentRepair.decide(wanted: false, registeredBuild: a, currentBuild: b, isAgentJob: false) == .none)
        // Without this build's hash nothing is changed.
        #expect(LoginAgentRepair.decide(wanted: true, registeredBuild: a, currentBuild: nil, isAgentJob: false) == .none)
        #expect(!LoginAgentRepair.isStale(wanted: true, registeredBuild: b, currentBuild: b))
        #expect(!LoginAgentRepair.isStale(wanted: false, registeredBuild: a, currentBuild: b))
    }

    @Test func theAgentsOwnProcessNeverUnregistersItself() {
        #expect(LoginAgentRepair.decide(wanted: true, registeredBuild: a, currentBuild: b, isAgentJob: true) == .recordOnly)
        #expect(LoginAgentRepair.isAgentJob(environment: ["XPC_SERVICE_NAME": "com.rehansyed.batterysync.mac.agent"]))
        #expect(!LoginAgentRepair.isAgentJob(environment: ["XPC_SERVICE_NAME": "application.com.rehansyed.batterysync.mac.1234"]))
        #expect(!LoginAgentRepair.isAgentJob(environment: [:]))
    }

    @Test func theRegisteringBuildIsKeptInState() {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("bs-agent-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: dir) }
        let s = AppState(directory: dir)
        #expect(s.loginAgentBuild == nil && AppState.existingLoginAgentBuild(directory: dir) == nil)
        s.setLoginAgentBuild(a)
        #expect(AppState(directory: dir).loginAgentBuild == a && AppState.existingLoginAgentBuild(directory: dir) == a)
        s.setLoginAgentBuild(nil)
        #expect(AppState(directory: dir).loginAgentBuild == nil)
    }

    /// The test runner is signed (at least ad hoc by the linker), so it has a code hash: 40 hex digits for SHA-1, 64 for SHA-256.
    @Test func thisBuildHasACodeHash() throws {
        let h = try #require(BuildIdentity.currentCDHash())
        #expect([40, 64].contains(h.count) && h.allSatisfy(\.isHexDigit) && h == h.lowercased())
        #expect(BuildIdentity.currentCDHash() == h)
    }
}
