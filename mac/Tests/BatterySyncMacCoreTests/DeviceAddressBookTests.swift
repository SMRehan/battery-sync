import Foundation
import Testing
@testable import BatterySyncMacCore

/// One device, one identity: the K6 case. Addresses here are documentation-style (02:00:5E:10:00:xx), never a real device's.
@Suite struct DeviceAddressBookTests {
    let now: Int64 = 1_796_000_000_000
    let addr = "02:00:5E:10:00:0A"

    func dir() -> URL {
        let d = FileManager.default.temporaryDirectory.appendingPathComponent("bs-book-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    /// The profiler lists the keyboard with its address and IDs but no battery (so it is no device row of its own).
    let profilerJSON = """
    {"SPBluetoothDataType":[{"device_connected":[
      {"Test Keys 75":{"device_address":"02:00:5E:10:00:0A","device_minorType":"Keyboard","device_productID":"0x024F","device_vendorID":"0x05AC","device_services":"0x800020 < HID ACL >"}},
      {"Test Buds":{"device_address":"02:00:5E:10:00:0B","device_batteryLevelMain":"80%","device_minorType":"Headset"}}],
     "device_not_connected":[{"Old Mouse":{"device_address":"02:00:5E:10:00:0C"}},{"No Address":{"device_minorType":"Mouse"}}]}]}
    """

    @Test func theProfilerTeachesEveryAddressItListsBatteryOrNot() {
        let ids = BluetoothProfilerReader.identities(json: Data(profilerJSON.utf8), nowMs: now)
        #expect(Set(ids.map(\.addr)) == [addr, "02:00:5E:10:00:0B", "02:00:5E:10:00:0C"])
        let keys = ids.first { $0.addr == addr }!
        #expect(keys.name == "test keys 75" && keys.vendorId == 0x05AC && keys.productId == 0x24F)
        // Only the buds are a device row (a battery level).
        #expect(BluetoothProfilerReader.parse(json: Data(profilerJSON.utf8), nowMs: now).map(\.name) == ["Test Buds"])
    }

    @Test func aReadingWithoutAnAddressGetsTheRememberedOne() {
        let book = DeviceAddressBook(directory: nil)
        book.learn(BluetoothProfilerReader.identities(json: Data(profilerJSON.utf8), nowMs: now))
        // The helper's accessory-list entry: name and IDs, no address.
        let accessory = BtDevice(name: "Test Keys 75", kind: .keyboard, level: 25, readingAtMs: now, src: "accessory", minorType: "Keyboard", vendorId: 0x05AC, productId: 0x24F)
        #expect(book.fill([accessory])[0].addr == addr)
        // IDs that disagree, or a name nobody knows, are left alone.
        var other = accessory; other.productId = 0x999
        #expect(book.fill([other])[0].addr == nil)
        #expect(book.fill([BtDevice(name: "Someone Else", level: 5, readingAtMs: now, src: "accessory")])[0].addr == nil)
        // A reading that has an address keeps it.
        let own = BtDevice(addr: "02:00:5E:10:00:99", name: "Test Keys 75", level: 25, readingAtMs: now, src: "hid")
        #expect(book.fill([own])[0].addr == "02:00:5E:10:00:99")
    }

    @Test func twoDevicesWithTheSameNameAreNotGuessed() {
        let book = DeviceAddressBook(directory: nil)
        book.learn([DeviceIdentity(addr: "02:00:5E:10:00:01", name: "Test Mouse", seenMs: now), DeviceIdentity(addr: "02:00:5E:10:00:02", name: "test mouse ", seenMs: now)])
        #expect(book.fill([BtDevice(name: "Test Mouse", level: 50, readingAtMs: now, src: "accessory")])[0].addr == nil)
        // The vendor and product IDs can tell them apart.
        book.learn([DeviceIdentity(addr: "02:00:5E:10:00:01", name: "Test Mouse", vendorId: 1, productId: 2, seenMs: now), DeviceIdentity(addr: "02:00:5E:10:00:02", name: "Test Mouse", vendorId: 1, productId: 3, seenMs: now)])
        #expect(book.fill([BtDevice(name: "Test Mouse", level: 50, readingAtMs: now, src: "accessory", vendorId: 1, productId: 3)])[0].addr == "02:00:5E:10:00:02")
    }

    @Test func theBookSurvivesARestartAndReadOnlyNeverWrites() {
        let d = dir(); defer { try? FileManager.default.removeItem(at: d) }
        let book = DeviceAddressBook(directory: d)
        book.learn([DeviceIdentity(addr: addr, name: "Test Keys 75", vendorId: 1, productId: 2, seenMs: now)])
        #expect(DeviceAddressBook(directory: d).address(name: "Test Keys 75", vendorId: nil, productId: nil) == addr)
        // Read-only: uses what is stored, learns in memory, writes nothing.
        let ro = DeviceAddressBook(directory: d, readOnly: true)
        ro.learn([DeviceIdentity(addr: "02:00:5E:10:00:0F", name: "Memory Only", seenMs: now)])
        #expect(ro.address(name: "Memory Only", vendorId: nil, productId: nil) == "02:00:5E:10:00:0F")
        #expect(DeviceAddressBook(directory: d).address(name: "Memory Only", vendorId: nil, productId: nil) == nil)
        let empty = dir(); defer { try? FileManager.default.removeItem(at: empty) }
        let missing = empty.appendingPathComponent("never-created")
        _ = DeviceAddressBook(directory: missing, readOnly: true)
        #expect(!FileManager.default.fileExists(atPath: missing.path))
    }

    @Test func theBookIsCapped() {
        let book = DeviceAddressBook(directory: nil)
        book.learn((0..<(DeviceAddressBook.maxEntries + 20)).map { DeviceIdentity(addr: String(format: "02:00:5E:10:%02X:%02X", $0 / 256, $0 % 256), name: "Dev \($0)", seenMs: now + Int64($0)) })
        #expect(book.all.count == DeviceAddressBook.maxEntries)
        #expect(book.address(name: "Dev 0", vendorId: nil, productId: nil) == nil && book.address(name: "Dev 219", vendorId: nil, productId: nil) != nil)
    }

    // MARK: The merge of one device's readings

    struct Fixed: BatteryDeviceReader {
        let name: String; let devices: [BtDevice]
        func read() -> [BtDevice] { devices }
    }

    @Test func oneDeviceReadThreeWaysIsOneEntryWithTheAddressAndTheFreshestLevel() {
        let profiler = BtDevice(addr: addr, name: "Test Keys 75", kind: .keyboard, level: 30, readingAtMs: now - 60_000, src: "profiler", minorType: "Keyboard", vendorId: 0x05AC, productId: 0x24F)
        let hid = BtDevice(addr: addr, name: "Test Keys 75", kind: .keyboard, level: 28, readingAtMs: now - 5_000, src: "hid", minorType: "Keyboard", vendorId: 0x05AC, productId: 0x24F)
        let accessory = BtDevice(name: "Test Keys 75", kind: .other, level: 25, readingAtMs: now, src: "accessory", vendorId: 0x05AC, productId: 0x24F)
        let out = DeviceReaders.readAll([Fixed(name: "p", devices: [profiler]), Fixed(name: "h", devices: [hid]), Fixed(name: "a", devices: [accessory])],
                                        book: DeviceAddressBook(directory: nil), nowMs: now)
        #expect(out.count == 1)
        #expect(out[0].addr == addr && out[0].level == 25 && out[0].readingAtMs == now && out[0].kind == .keyboard && out[0].src == "profiler")
    }

    /// The case behind the duplicate row: this moment only the helper's entry (no address) is there, but the profiler taught the book.
    @Test func anAddresslessReadingAloneStillCarriesTheKnownAddress() {
        let book = DeviceAddressBook(directory: nil)
        book.learn(BluetoothProfilerReader.identities(json: Data(profilerJSON.utf8), nowMs: now))
        let accessory = BtDevice(name: "Test Keys 75", kind: .keyboard, level: 25, readingAtMs: now, src: "accessory", minorType: "Keyboard", vendorId: 0x05AC, productId: 0x24F)
        let out = DeviceReaders.readAll([Fixed(name: "a", devices: [accessory])], book: book, nowMs: now)
        #expect(out.count == 1 && out[0].addr == addr)
        // Without a book nothing changes (read-only callers).
        #expect(DeviceReaders.readAll([Fixed(name: "a", devices: [accessory])], book: nil, nowMs: now)[0].addr == nil)
    }

    @Test func afterTheFillAnAddresslessAndAnAddressedReadingAreJoined() {
        let book = DeviceAddressBook(directory: nil)
        book.learn([DeviceIdentity(addr: addr, name: "Test Keys 75", seenMs: now)])
        // Different names for the same hardware ("Test Keys 75" vs "test keys 75 ") and an address only the book knows.
        let a = BtDevice(addr: addr, name: "Test Keys 75", kind: .keyboard, level: 40, readingAtMs: now - 1_000, src: "hid")
        let b = BtDevice(name: "test keys 75 ", kind: .other, level: 39, readingAtMs: now, src: "accessory")
        let out = DeviceReaders.readAll([Fixed(name: "h", devices: [a]), Fixed(name: "a", devices: [b])], book: book, nowMs: now)
        #expect(out.count == 1 && out[0].addr == addr && out[0].level == 39)
    }
}

@Suite struct DeviceAddressBookIsolationTests {
    private func modified() -> Date? {
        let path = AppState.defaultDirectory().appendingPathComponent("device-addresses.json").path
        return (try? FileManager.default.attributesOfItem(atPath: path))?[.modificationDate] as? Date
    }

    /// A test that reads devices without naming a book must never write the app's own (real) address book.
    @Test func readAllWithoutABookTouchesNoFile() {
        struct One: BatteryDeviceReader { let name = "one"; let d: BtDevice; func read() -> [BtDevice] { [d] } }
        let before = modified()
        _ = DeviceReaders.readAll([One(d: BtDevice(addr: "02:00:5E:10:00:01", name: "Test Buds", kind: .earbuds, level: 50, readingAtMs: 1, src: "profiler"))])
        #expect(modified() == before)
    }
}
