import Foundation

/// Reads this Mac's own MagicDNS name from Tailscale's local CLI so it can send it in every frame (`net`). No API keys and no
/// control-plane calls: only the local `tailscale status --json` of the daemon on this Mac.
public enum TailscaleInfo {
    /// `Self.DNSName` of `tailscale status --json` without its trailing dot; nil when absent or Tailscale is stopped.
    public static func selfName(fromStatusJSON data: Data) -> String? {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        if let state = root["BackendState"] as? String, state != "Running" { return nil }
        guard let me = root["Self"] as? [String: Any], let name = me["DNSName"] as? String else { return nil }
        let trimmed = name.hasSuffix(".") ? String(name.dropLast()) : name
        return trimmed.isEmpty ? nil : trimmed
    }

    static let cliPaths = ["/opt/homebrew/bin/tailscale", "/usr/local/bin/tailscale", "/Applications/Tailscale.app/Contents/MacOS/Tailscale"]

    /// Runs the first CLI found (3 s limit); nil when there is none or it fails. Call off the main thread.
    public static func selfName(timeout: TimeInterval = 3) -> String? {
        guard let path = cliPaths.first(where: { FileManager.default.isExecutableFile(atPath: $0) }) else { return nil }
        let p = Process()
        p.executableURL = URL(fileURLWithPath: path)
        p.arguments = ["status", "--json"]
        let out = Pipe()
        p.standardOutput = out
        p.standardError = FileHandle.nullDevice
        do { try p.run() } catch { return nil }
        let killer = DispatchWorkItem { if p.isRunning { p.terminate() } }
        DispatchQueue.global().asyncAfter(deadline: .now() + timeout, execute: killer)
        let data = out.fileHandleForReading.readDataToEndOfFile()
        p.waitUntilExit()
        killer.cancel()
        return p.terminationStatus == 0 ? selfName(fromStatusJSON: data) : nil
    }
}
