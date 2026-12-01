import AppKit
import BatterySyncMacCore
import SwiftUI

/// App side of the Mac-to-Mac link (docs/design/mac-to-mac-link.md): owns the link service, keeps the peers' last frames for the
/// display merge and the link status for the status window. Everything it holds is display-only. Kept apart from AppModel so the
/// hooks there stay a few lines.
@MainActor
final class PeerLinkModel: ObservableObject {
    @Published private(set) var status = PeerLinkStatus.empty
    @Published private(set) var snapshots: [PeerSnapshot] = []
    let service: PeerLinkService?
    let keys: PeerKeyStore
    private let store: PeerStore

    /// Called (main actor) when a peer's data arrived or a peer was forgotten: the display merge reruns.
    var onChange: (() -> Void)?
    /// Called (main actor) with the pairing events for notifications and the floating panel.
    var onPairingEvent: ((PeerPairingEvent) -> Void)?

    /// `live: false` builds a model with no listener (the `--render-preview` boards and `--status`).
    init(live: Bool, snapshots source: SnapshotService, identity: MacIdentity, bundled: Bool) {
        let dir = live ? AppState.defaultDirectory() : nil
        keys = live ? Self.standardKeyStore() : MemoryPeerKeyStore()
        store = PeerStore(directory: dir)
        self.snapshots = store.snapshots()
        guard live else { service = nil; return }
        var config = PeerLinkService.Config()
        config.bonjour = bundled  // Bonjour needs the bundle's Info.plist (NSBonjourServices)
        let svc = PeerLinkService(identity: { identity }, keys: keys, store: store, config: config,
                                  frameSource: { let d = source.document(); return (d.mac.battery, d.devices) })
        service = svc
        svc.onStatus = { [weak self] s in Task { @MainActor in self?.status = s } }
        svc.onPeerData = { [weak self] snap in Task { @MainActor in self?.received(snap) } }
        svc.onPairingEvent = { [weak self] e in Task { @MainActor in self?.onPairingEvent?(e) } }
        if bundled { svc.enableBluetooth(PeerBleCentral()) }
        svc.start()
        status = svc.status()
    }

    /// The Keychain stores of the app. With `--data-dir` (a second instance) they get their own services, so such an instance never
    /// reads or writes the real keys.
    nonisolated static func standardKeyStore() -> PeerKeyStore {
        AppState.directoryOverride == nil ? KeychainPeerKeyStore() : KeychainPeerKeyStore(service: "\(KeychainPeerKeyStore.defaultService).dev.\(folderTag(AppState.defaultDirectory()))")
    }

    /// The Keychain services of the two stores above, for the key access check (KeyAccess.swift).
    nonisolated static func keyServices() -> (phone: String, peers: String) {
        (standardPhoneKeyStore().service, (standardKeyStore() as? KeychainPeerKeyStore)?.service ?? KeychainPeerKeyStore.defaultService)
    }

    nonisolated static func standardPhoneKeyStore() -> KeychainKeyStore {
        AppState.directoryOverride == nil ? KeychainKeyStore() : KeychainKeyStore(service: "com.rehansyed.batterysync.mac.pairing.dev.\(folderTag(AppState.defaultDirectory()))")
    }

    /// A short tag of the data folder, so a `--data-dir` instance never touches the real Keychain items.
    nonisolated static func folderTag(_ url: URL) -> String {
        var h: UInt64 = 1469598103934665603
        for b in url.standardizedFileURL.path.utf8 { h = (h ^ UInt64(b)) &* 1099511628211 }
        return String(h, radix: 16)
    }

    private func received(_ snap: PeerSnapshot) {
        snapshots.removeAll { $0.macId == snap.macId }
        snapshots.append(snap)
        onChange?()
    }

    // MARK: Triggers

    func contentChanged() { service?.contentChanged() }
    func didWake() { service?.didWake() }

    // MARK: Actions

    func openPairing() { service?.openPairingWindow() }
    func closePairing() { service?.closePairingWindow() }
    func pair(with c: PairingCandidate) { service?.startPairing(candidate: c) }
    func pair(host: String) { service?.startPairing(host: host) }
    func confirmPairing() { service?.confirmPairing() }
    func cancelPairing() { service?.cancelPairing() }
    func pairAgain(_ macId: String) { service?.allowRepair(macId); service?.openPairingWindow() }
    func setTailscaleName(_ macId: String, _ name: String) { service?.setTailscaleName(macId, name) }
    func syncNow() { service?.syncNow() }

    /// Forget on this Mac: only that peer's key and stored data.
    func forget(_ macId: String) {
        service?.forget(macId)
        snapshots.removeAll { $0.macId == macId }
        onChange?()
    }

    /// Test and preview aid.
    func setPreview(snapshots: [PeerSnapshot], status: PeerLinkStatus) { self.snapshots = snapshots; self.status = status }
}
