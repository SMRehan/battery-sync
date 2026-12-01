import Foundation
import Security

// The login agent (SMAppService.agent) after an update (docs/mac-companion.md, "The Mac app").
//
// Registering the agent records a launch requirement for the app. The app is signed with a self-signed certificate (no Team
// ID), so that requirement pins the registering build's exact code hash, like the Keychain's partition list. After an update
// launchd refuses to start the new build ("spawn failed", exit 78 EX_CONFIG, "needs LWCR update") while SMAppService still says
// "enabled", so the app would not start at the next login. The app keeps the code hash of the build that registered the agent
// in state.json and, when another build finds the agent on, registers it again.

/// This build's code hash (the signature's CDHash), lowercase hex; nil when it cannot be read.
public enum BuildIdentity {
    public static func currentCDHash() -> String? {
        var code: SecCode?
        guard SecCodeCopySelf(SecCSFlags(), &code) == errSecSuccess, let code else { return nil }
        var staticCode: SecStaticCode?
        guard SecCodeCopyStaticCode(code, SecCSFlags(), &staticCode) == errSecSuccess, let staticCode else { return nil }
        var info: CFDictionary?
        guard SecCodeCopySigningInformation(staticCode, SecCSFlags(rawValue: kSecCSSigningInformation), &info) == errSecSuccess,
              let dict = info as? [String: Any], let unique = dict[kSecCodeInfoUnique as String] as? Data else { return nil }
        return unique.hex
    }
}

public enum LoginAgentRepair {
    public static let agentLabel = "com.rehansyed.batterysync.mac.agent"

    public enum Action: Equatable, Sendable {
        case none
        /// Unregister and register the agent again, then store `currentBuild`.
        case reregister
        /// This process is the agent's own job: unregistering would make launchd stop it. Only remember the build.
        case recordOnly
    }

    /// - Parameters:
    ///   - wanted: the agent is on (enabled, or waiting for approval in System Settings); off means the user's choice stands.
    ///   - registeredBuild: the code hash stored when the agent was last registered (nil for builds before this check).
    ///   - currentBuild: this build's code hash (nil when it cannot be read: then nothing is done).
    ///   - isAgentJob: this process was started by the agent itself.
    public static func decide(wanted: Bool, registeredBuild: String?, currentBuild: String?, isAgentJob: Bool) -> Action {
        guard wanted, let current = currentBuild, registeredBuild != current else { return .none }
        return isAgentJob ? .recordOnly : .reregister
    }

    /// Whether the agent is on but was registered by another build, so launchd will not start this one.
    public static func isStale(wanted: Bool, registeredBuild: String?, currentBuild: String?) -> Bool {
        decide(wanted: wanted, registeredBuild: registeredBuild, currentBuild: currentBuild, isAgentJob: false) == .reregister
    }

    /// launchd names a job's process with XPC_SERVICE_NAME = its label.
    public static func isAgentJob(environment: [String: String] = ProcessInfo.processInfo.environment) -> Bool {
        environment["XPC_SERVICE_NAME"] == agentLabel
    }
}
