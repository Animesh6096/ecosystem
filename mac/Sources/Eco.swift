import AppKit
import CoreImage.CIFilterBuiltins
import CryptoKit
import IOKit.ps
import Network
import ServiceManagement
import SwiftUI
import UserNotifications

// Protocol: see docs/PROTOCOL.md. Mac is the server; the phone finds it via Bonjour.

let defaults = UserDefaults.standard
let macName = Host.current().localizedName ?? "Mac"
let center = UNUserNotificationCenter.current()

struct Hello: Codable { var name, pk, e: String; var pair: Bool? }

@MainActor @Observable final class Eco: NSObject, UNUserNotificationCenterDelegate, NSWindowDelegate {
    var peer: String?
    var pairURI: String?
    var phoneName = defaults.string(forKey: "phoneName")
    var battery: Int?
    var charging = false
    var signal = 0
    var notificationsOff = false
    var media = (title: "", artist: "", playing: false)
    var browser: NSRunningApplication?
    var call: String? { didSet { if call == nil { inCall = nil; callPanel?.orderOut(nil); ringer?.stop() } else { showCall(); ringer?.loops = true; ringer?.play() } } }
    @ObservationIgnored let ringer = NSSound(contentsOfFile: "/System/Library/PrivateFrameworks/ToneLibrary.framework/Versions/A/Resources/Ringtones/Opening.m4r", byReference: true) // FaceTime's default ringtone
    var callPhoto: NSImage?
    /// Answered from the Mac with the phone's Telecom companion bound: the banner turns into in-call controls.
    var inCall: (state: String, since: Date, muted: Bool, speaker: Bool, hold: Bool)?
    var ringing = false
    var display: PhoneDisplay? // phone as a second monitor, while on
    var phoneIP: String?
    var adbPort: Int? // phone's wireless debugging port (WirelessAdb.kt): no cable needed after a reboot
    var dir = (path: "Download", items: [PhoneFile](), error: "") // phone file browser; paths relative to shared storage
    var apps: [PhoneApp] = [] // phone launcher apps, for app windows
    @ObservationIgnored var mirrors: [String: Process] = [:] // "" = whole screen, else package
    @ObservationIgnored var lastClip = ""
    @ObservationIgnored var clipPending = 0
    @ObservationIgnored var pasteThrough = -1 // pasteboard changeCount that another app pasted with a synthetic ⌘V (dictation/snippet tools): not a copy
    @ObservationIgnored var pasteTap: CFMachPort?
    @ObservationIgnored var callPanel: NSPanel?
    @ObservationIgnored var token: Data?
    @ObservationIgnored var session: Session?
    @ObservationIgnored var clipCount = NSPasteboard.general.changeCount
    @ObservationIgnored var incoming: [String: (FileHandle, URL)] = [:]
    @ObservationIgnored let key = loadKey()
    override init() {
        super.init()
        center.delegate = self
        center.requestAuthorization(options: [.alert, .sound]) { _, _ in }
        let mute = UNNotificationAction(identifier: "mute", title: "Turn Off for This App", options: .destructive)
        center.setNotificationCategories([.init(identifier: "reply", actions: [UNTextInputNotificationAction(identifier: "reply", title: "Reply", textInputButtonTitle: "Send", textInputPlaceholder: "Message"), mute], intentIdentifiers: []),
                                          .init(identifier: "notif", actions: [mute], intentIdentifiers: [])])
        if Bundle.main.bundlePath.hasPrefix("/Applications"), SMAppService.mainApp.status != .enabled { try? SMAppService.mainApp.register() }
        if CommandLine.arguments.contains("--pair") { togglePair(); print(pairURI!); fflush(stdout) }
        Task { // listener can die on sleep/network changes; bring it back
            while true {
                try? await NetworkListener(for: .bonjour(name: macName, type: "_eco._tcp")) { TCP() }.run { c in do { try await self.serve(c) } catch { NSLog("eco: %@", "\(error)") } }
                try? await Task.sleep(for: .seconds(2))
            }
        }
        Task { while true { try? await Task.sleep(for: .milliseconds(500)); pollClipboard() } }
        Task { while pasteTap == nil { watchPastes(); try? await Task.sleep(for: .seconds(10)) } } // needs Accessibility; retries until granted
        Task { try? await Task.sleep(for: .seconds(1)); installDrop(); NSApp.servicesProvider = self; NSUpdateDynamicServices() } // status item window exists after launch
        NSWorkspace.shared.notificationCenter.addObserver(forName: NSWorkspace.didActivateApplicationNotification, object: nil, queue: .main) { n in
            let a = n.userInfo?[NSWorkspace.applicationUserInfoKey] as? NSRunningApplication
            if browsers[a?.bundleIdentifier ?? ""] != nil { MainActor.assumeIsolated { self.browser = a } }
        }
    }

    func serve(_ c: NetworkConnection<TCP>) async throws {
        let ch = try await c.frame(), h = try JSONDecoder().decode(Hello.self, from: ch)
        let pairing = h.pair == true && token != nil
        guard pairing || h.pk == defaults.string(forKey: "phoneKey") else { return NSLog("eco: unknown phone %@", h.name) }
        let e = P256.KeyAgreement.PrivateKey()
        let sh = try JSONEncoder().encode(Hello(name: macName, pk: key.publicKey.derRepresentation.b64, e: e.publicKey.derRepresentation.b64))
        try await c.frame(sh)
        let cpk = try P256.KeyAgreement.PublicKey(derRepresentation: h.pk.unb64), ce = try P256.KeyAgreement.PublicKey(derRepresentation: h.e.unb64)
        let ikm = try dh(e, ce) + dh(key, ce) + dh(e, cpk) + (pairing ? token! : Data())
        let salt = Data(SHA256.hash(data: ch + sh))
        let s = Session(c, tx: hkdf(ikm, salt, "s2c"), rx: hkdf(ikm, salt, "c2s"))
        phoneIP = try await s.recv()["ip"] as? String // decrypts only if the phone holds its key (and the pairing token)
        if pairing {
            defaults.set(h.pk, forKey: "phoneKey"); defaults.set(h.name, forKey: "phoneName")
            phoneName = h.name; token = nil; pairURI = nil
        }
        try await s.send(["t": "info", "name": macName, "os": "macOS " + ProcessInfo.processInfo.operatingSystemVersionString.replacingOccurrences(of: "Version ", with: "")])
        session = s; peer = h.name
        defer { if session === s { session = nil; peer = nil; battery = nil } }
        while true { try handle(try await within(50) { try await s.recv() }) } // phone heartbeats every 20 s; silence = gone
    }

    func handle(_ m: [String: Any]) throws {
        switch m["t"] as? String {
        case "hb":
            let b = m["bat"] as? Int ?? 0, c = m["chg"] as? Bool ?? false, phone = peer ?? "Phone"
            if let old = battery { // alert on crossing, not every heartbeat
                if b <= 20, old > 20, !c { notify("\(phone) battery low", "\(b)% remaining") }
                if b == 100, old < 100, c { notify("\(phone) is fully charged") }
            }
            battery = b; charging = c; signal = m["sig"] as? Int ?? 0
            send(macStatus())
        case "lock": Process.launchedProcess(launchPath: "/usr/bin/pmset", arguments: ["displaysleepnow"]) // locks if password-on-wake is on
        case "clipimg":
            let d = (m["data"] as? String ?? "").unb64, pb = NSPasteboard.general
            lastClip = "img:\(d.hashValue)"
            pb.clearContents(); pb.setData(d, forType: .png); clipCount = pb.changeCount
        case "ping": notify("Ping from \(peer ?? "phone")")
        case "clip":
            let pb = NSPasteboard.general
            lastClip = m["text"] as? String ?? ""
            pb.clearContents(); pb.setString(lastClip, forType: .string); clipCount = pb.changeCount
        case "notif":
            let key = m["key"] as? String ?? "", app = m["app"] as? String ?? ""
            center.removeDeliveredNotifications(withIdentifiers: [key]) // chat apps update one notification per thread; re-post so each message banners
            let title = m["title"] as? String ?? "", text = m["text"] as? String ?? "", code = otp("\(title) \(text)")
            if let code { // concealed: clipboard managers skip it, and so does our own sync back to the phone
                let pb = NSPasteboard.general
                lastClip = code; pb.clearContents(); pb.setString(code, forType: .string); pb.setData(Data(), forType: .init("org.nspasteboard.ConcealedType")); clipCount = pb.changeCount
            }
            notify(title, text, sub: code.map { "\(app) · Code \($0) copied" } ?? app, id: key, info: ["key": key, "pkg": m["pkg"] as? String ?? ""], category: m["reply"] as? Bool == true ? "reply" : "notif", sound: false)
        case "unnotif": center.removeDeliveredNotifications(withIdentifiers: [m["key"] as? String ?? ""])
        case "file": try receive(m)
        case "call": callPhoto = NSImage(data: (m["photo"] as? String ?? "").unb64); call = m["name"] as? String
        case "callend": call = nil; inCall = nil
        case "incall": inCall = (m["state"] as? String ?? "", Date(timeIntervalSince1970: ((m["since"] as? NSNumber)?.doubleValue ?? 0) / 1000),
                                 m["muted"] as? Bool ?? false, m["speaker"] as? Bool ?? false, m["hold"] as? Bool ?? false)
        case "mirror": mirror()
        case "ls": dir = (m["path"] as? String ?? "", (m["items"] as? [[String: Any]] ?? []).map {
            PhoneFile(n: $0["n"] as? String ?? "", d: $0["d"] as? Bool ?? false, s: ($0["s"] as? NSNumber)?.int64Value ?? 0, m: ($0["m"] as? NSNumber)?.doubleValue ?? 0) }, m["err"] as? String ?? "")
        case "apps": apps = (m["list"] as? [[String: String]] ?? []).map { PhoneApp(p: $0["p"] ?? "", n: $0["n"] ?? "") }
        case "ringend": ringing = false
        case "adb": adbPort = m["port"] as? Int
        case "media": media = (m["title"] as? String ?? "", m["artist"] as? String ?? "", m["playing"] as? Bool ?? false)
        case "open":
            if let u = URL(string: m["url"] as? String ?? ""), ["http", "https"].contains(u.scheme) { NSWorkspace.shared.open(u) }
        default: break
        }
    }

    // Call audio stays on the phone: macOS refuses Bluetooth hands-free audio (SCO) for third-party apps, both directions (tested).
    /// answer keeps the banner: the phone either sends in-call state (companion bound) or callend (dialer intent fallback).
    func callAction(_ act: String, key: String = "") {
        send(["t": "call", "act": act, "key": key])
        if ["silence", "answer"].contains(act) { ringer?.stop() } else if act == "decline" || act == "end" { call = nil; inCall = nil }
    }

    /// Floating, non-activating glass panel in the top-right corner, like Continuity's call alert.
    func showCall() {
        let p = callPanel ?? NSPanel(contentRect: .zero, styleMask: [.titled, .fullSizeContentView, .nonactivatingPanel], backing: .buffered, defer: false)
        (p.titlebarAppearsTransparent, p.titleVisibility, p.isMovableByWindowBackground, p.level, p.backgroundColor) = (true, .hidden, true, .floating, .clear)
        p.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        [NSWindow.ButtonType.closeButton, .miniaturizeButton, .zoomButton].forEach { p.standardWindowButton($0)?.isHidden = true }
        p.contentView = NSHostingView(rootView: CallView(eco: self))
        p.setContentSize(p.contentView!.fittingSize)
        if let f = NSScreen.main?.visibleFrame { p.setFrameTopLeftPoint(.init(x: f.maxX - p.frame.width - 12, y: f.maxY - 12)) }
        p.orderFrontRegardless(); callPanel = p
        let c = call; Task { try? await Task.sleep(for: .seconds(60)); if call == c && inCall == nil { call = nil } } // safety net if no end event arrives
    }

    /// Sends the front tab of the last-used browser to the phone (asks once for Automation permission).
    func openOnPhone() {
        guard let id = browser?.bundleIdentifier, let s = browsers[id] else { return }
        var err: NSDictionary?
        if let url = NSAppleScript(source: "tell application id \"\(id)\" to return \(s)")?.executeAndReturnError(&err).stringValue { send(["t": "open", "url": url]) }
    }

    func send(_ m: [String: Any]) { Task { try? await session?.send(m) } }

    /// Phone as a second monitor: listen, hand the phone a port + one-time key; it opens a full-screen viewer and connects.
    func toggleDisplay() {
        if let d = display { return d.stop() }
        // The whole-screen mirror runs with --turn-screen-off, which would black out the phone; scrcpy restores the screen as it quits.
        if let p = mirrors[""], p.isRunning, let pid = scrcpy(of: p)?.processIdentifier { kill(pid, SIGTERM) }
        _ = AXIsProcessTrustedWithOptions([kAXTrustedCheckOptionPrompt.takeUnretainedValue(): true] as CFDictionary) // touches become clicks
        let d = PhoneDisplay(); display = d
        d.onEnd = { [weak self] in if self?.display === d { self?.display = nil } }
        do { try d.start { port in self.send(["t": "display", "port": Int(port), "k": d.key.withUnsafeBytes { Data($0) }.b64]) } } catch { display = nil }
    }

    func checkNotifications() { Task { notificationsOff = await center.notificationSettings().authorizationStatus != .authorized } }

    func pollClipboard() {
        let pb = NSPasteboard.general
        if pb.changeCount != clipCount { clipCount = pb.changeCount; clipPending = 3; return } // must stay unchanged 1.5 s: dictation apps (Wispr Flow: plain text, no marker) swap and restore faster
        guard clipPending > 0 else { return }
        clipPending -= 1; if clipPending > 0 { return }
        // Skip passwords and transient writes; skip repeats (dictation apps like Wispr Flow paste via the clipboard, then restore the old item).
        let skip = ["Concealed", "Transient", "AutoGenerated"].map { NSPasteboard.PasteboardType("org.nspasteboard.\($0)Type") }
        guard Set(pb.types ?? []).isDisjoint(with: skip), pb.changeCount != pasteThrough else { return }
        if let s = pb.string(forType: .string) { if s != lastClip { lastClip = s; send(["t": "clip", "text": s]) } }
        else if let img = NSImage(pasteboard: pb), let png = NSBitmapImageRep(data: img.tiffRepresentation ?? Data())?.representation(using: .png, properties: [:]),
                "img:\(png.hashValue)" != lastClip { lastClip = "img:\(png.hashValue)"; send(["t": "clipimg", "data": png.b64]) }
    }

    /// Wispr Flow and similar tools type by putting text on the clipboard and posting ⌘V, sometimes leaving it there or
    /// restoring the old item late. A ⌘V that a process posts (non-zero source pid; your own keyboard's is 0) marks the
    /// current clipboard as paste-through, so it never syncs.
    func watchPastes() {
        let cb: CGEventTapCallBack = { _, type, e, me in
            let eco = Unmanaged<Eco>.fromOpaque(me!).takeUnretainedValue()
            if type == .tapDisabledByTimeout || type == .tapDisabledByUserInput { DispatchQueue.main.async { eco.pasteTap.map { CGEvent.tapEnable(tap: $0, enable: true) } } }
            else if e.flags.contains(.maskCommand), e.getIntegerValueField(.keyboardEventKeycode) == 9 {
                if e.getIntegerValueField(.eventSourceUnixProcessID) != 0 { DispatchQueue.main.async { eco.pasteThrough = NSPasteboard.general.changeCount } }
            }
            return Unmanaged.passUnretained(e)
        }
        guard let t = CGEvent.tapCreate(tap: .cgSessionEventTap, place: .headInsertEventTap, options: .defaultTap,
                                        eventsOfInterest: CGEventMask(1 << CGEventType.keyDown.rawValue), callback: cb, userInfo: Unmanaged.passUnretained(self).toOpaque()) else { return }
        CFRunLoopAddSource(CFRunLoopGetMain(), CFMachPortCreateRunLoopSource(nil, t, 0), .commonModes)
        pasteTap = t
    }

    /// Files travel as 1 MB base64 chunks: {t:file, name, off, last, data}.
    func receive(_ m: [String: Any]) throws {
        let name = m["name"] as? String ?? "file", auto = m["auto"] as? Bool == true
        if m["off"] as? Int == 0 {
            let u = freshURL(name, in: auto ? URL.picturesDirectory.appending(path: "Ecosystem") : .downloadsDirectory)
            FileManager.default.createFile(atPath: u.path, contents: nil)
            incoming[name] = (try FileHandle(forWritingTo: u), u)
        }
        guard let (h, u) = incoming[name] else { return }
        try h.write(contentsOf: Data(base64Encoded: m["data"] as? String ?? "") ?? Data())
        if m["last"] as? Bool == true {
            try h.close(); incoming[name] = nil
            let copy = m["clip"] as? Bool == true || auto && name.localizedCaseInsensitiveContains("screenshot") // camera/scan results + screenshots go on the clipboard
            if copy { let pb = NSPasteboard.general; pb.clearContents(); pb.writeObjects([NSImage(contentsOf: u) ?? u as NSURL]); clipCount = pb.changeCount; clipPending = 0 }
            notify(copy ? "\(u.lastPathComponent) from \(peer ?? "phone")" : "Received \(u.lastPathComponent)", copy ? "Copied — paste anywhere" : "Click to show in Finder", info: ["path": u.path], sound: !auto)
        }
    }

    /// Drop files on the menu bar icon: the status item's window forwards drag events to its delegate.
    func installDrop() {
        for w in NSApp.windows where String(describing: type(of: w)).contains("StatusBar") { w.registerForDraggedTypes([.fileURL]); w.delegate = self }
    }
    nonisolated func draggingEntered(_ s: NSDraggingInfo) -> NSDragOperation { .copy }
    nonisolated func performDragOperation(_ s: NSDraggingInfo) -> Bool {
        let urls = s.draggingPasteboard.readObjects(forClasses: [NSURL.self]) as? [URL] ?? []
        Task { @MainActor in for u in urls { try? await sendFile(u) } }
        return !urls.isEmpty
    }

    /// Phone mirroring via scrcpy over wireless adb: the phone's wireless debugging port when it told us (survives reboots),
    /// else legacy adb-over-Wi-Fi on 5555, which needs USB once and lasts until the phone reboots.
    /// One window only: while it runs, Mirror just brings it to the front.
    /// Gesture navigation can't be done with a mouse, so the phone shows Back/Home/Recents buttons while mirrored.
    /// With `app`, that app runs alone in its own window on a hidden second display, leaving the phone free; else the whole screen, phone screen off.
    func mirror(_ app: PhoneApp? = nil) {
        if let p = mirrors[app?.p ?? ""], p.isRunning { return front(p) }
        guard let ip = phoneIP, ip.allSatisfy({ $0.isNumber || $0 == "." }) else { return }
        let title = (app?.n ?? peer ?? "Phone").filter { $0 != "'" }
        let opts = app.map { "--new-display --start-app='\($0.p.filter { $0.isLetter || $0.isNumber || "._".contains($0) })'" } ?? "--turn-screen-off"
        let p = Process()
        p.executableURL = URL(filePath: "/bin/zsh")
        p.arguments = ["-c", """
            export PATH=/opt/homebrew/bin:$PATH; d=\(ip):\(adbPort ?? 5555)
            adb connect $d >/dev/null 2>&1; adb -s $d get-state >/dev/null 2>&1 || { d=\(ip):5555; adb connect $d; adb -s $d get-state || { adb -d tcpip 5555 && sleep 3 && adb connect $d; }; } >/dev/null 2>&1
            nav() { adb -s $d shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.$1; }
            \(app == nil ? "adb -s $d shell cmd overlay list | grep -q 'x] com.android.internal.systemui.navbar.gestural' && g=1 && nav threebutton" : "")
            m() { scrcpy -s $d --window-title '\(title)' --stay-awake \(opts); }; m || { sleep 2; m; }; r=$? # first try can race the switch to Wi-Fi
            [ -n "$g" ] && nav gestural; exit $r
            """]
        p.terminationHandler = { if $0.terminationStatus != 0 { notify("Couldn't mirror your phone", "Plug it in by USB once (with USB debugging on), then try again.") } }
        try? p.run()
        mirrors[app?.p ?? ""] = p
    }

    /// Activates the scrcpy window that the zsh wrapper `p` started (none yet while it's still connecting).
    func front(_ p: Process) { scrcpy(of: p)?.activate() }

    func scrcpy(of p: Process) -> NSRunningApplication? {
        NSWorkspace.shared.runningApplications.first { a in
            var i = proc_bsdinfo()
            return a.executableURL?.lastPathComponent == "scrcpy" && proc_pidinfo(a.processIdentifier, PROC_PIDTBSDINFO, 0, &i, Int32(MemoryLayout<proc_bsdinfo>.size)) > 0
                && i.pbi_ppid == UInt32(p.processIdentifier)
        }
    }

    /// Services menu "Send to Phone" (right-click in any app): files transfer, a link opens on the phone, other text goes to its clipboard.
    @objc func sendToPhone(_ pb: NSPasteboard, userData: String?, error: AutoreleasingUnsafeMutablePointer<NSString>) {
        guard session != nil else { return notify("Phone not connected") }
        if let files = pb.readObjects(forClasses: [NSURL.self], options: [.urlReadingFileURLsOnly: true]) as? [URL], !files.isEmpty {
            Task { for u in files { try? await sendFile(u) } }
        } else if let t = (pb.string(forType: .string) ?? (pb.readObjects(forClasses: [NSURL.self]) as? [URL])?.first?.absoluteString)?.trimmingCharacters(in: .whitespacesAndNewlines) {
            send(t.range(of: #"^https?://\S+$"#, options: .regularExpression) != nil ? ["t": "open", "url": t] : ["t": "clip", "text": t])
        }
    }

    func ls(_ path: String) { send(["t": "ls", "path": path]) }

    func sendFiles() {
        NSApp.activate()
        let p = NSOpenPanel(); p.allowsMultipleSelection = true
        guard p.runModal() == .OK else { return }
        Task { for u in p.urls { try? await sendFile(u) } }
    }

    func sendFile(_ u: URL) async throws {
        let h = try FileHandle(forReadingFrom: u); defer { try? h.close() }
        var off = 0, d = Data()
        repeat {
            d = try h.read(upToCount: 1 << 20) ?? Data()
            try await session?.send(["t": "file", "name": u.lastPathComponent, "off": off, "last": d.count < 1 << 20, "data": d.base64EncodedString()])
            off += d.count
        } while d.count == 1 << 20
    }

    func togglePair() {
        guard pairURI == nil else { pairURI = nil; token = nil; return }
        let t = Data((0..<16).map { _ in UInt8.random(in: .min ... .max) })
        var u = URLComponents(string: "eco://pair")!
        u.queryItems = [.init(name: "n", value: macName), .init(name: "k", value: key.publicKey.derRepresentation.b64), .init(name: "t", value: t.b64)]
        token = t; pairURI = u.string
    }

    func forget() {
        ["phoneKey", "phoneName"].forEach(defaults.removeObject)
        phoneName = nil; session = nil; peer = nil
    }

    nonisolated func userNotificationCenter(_ c: UNUserNotificationCenter, willPresent n: UNNotification) async -> UNNotificationPresentationOptions { [.banner, .list, .sound] }

    nonisolated func userNotificationCenter(_ c: UNUserNotificationCenter, didReceive r: UNNotificationResponse) async {
        let info = r.notification.request.content.userInfo, text = (r as? UNTextInputNotificationResponse)?.userText
        await MainActor.run {
            if r.actionIdentifier == "mute" { send(["t": "mute", "pkg": info["pkg"] as? String ?? ""]) } // phone owns the muted list
            else if let text { send(["t": "reply", "key": info["key"] as? String ?? "", "text": text]) }
            else if r.actionIdentifier == UNNotificationDefaultActionIdentifier, let key = info["key"] as? String { send(["t": "tap", "key": key]); mirror() } // opens it on the phone
            else if let p = info["path"] as? String { NSWorkspace.shared.activateFileViewerSelecting([URL(filePath: p)]) }
        }
    }
}

/// One-time code in a notification: needs a code word, then the first 4–8 digit number that isn't money, a masked card/account, a date or a time.
func otp(_ s: String) -> String? {
    guard s.range(of: #"\b(otp|code|passcode|pin|verification|verify|one[- ]time|2fa|security|login|sign[- ]in)\b"#, options: [.regularExpression, .caseInsensitive]) != nil,
          let re = try? NSRegularExpression(pattern: #"(?<![\w₹$€£*.,:/])(?<!\d-)(\d{3}[ -]\d{3}|\d{4,8})(?![\w%]|[.,:/-]\d)"#) else { return nil }
    let ns = s as NSString
    return re.matches(in: s, range: NSRange(location: 0, length: ns.length)).lazy.filter { m in
        ns.substring(to: m.range.location).range(of: #"(rs\.?|inr|usd|eur|ending( in)?|a/?c|acct|card|no\.?)\s*$"#, options: [.regularExpression, .caseInsensitive]) == nil
    }.first.map { ns.substring(with: $0.range).filter(\.isNumber) }
}

struct PhoneFile: Identifiable, Hashable { var id: String { n }; let n: String, d: Bool, s: Int64, m: Double }

struct PhoneApp: Hashable { let p: String, n: String }

final class Session {
    let c: NetworkConnection<TCP>, tx: SymmetricKey, rx: SymmetricKey
    var nt: UInt64 = 0, nr: UInt64 = 0
    init(_ c: NetworkConnection<TCP>, tx: SymmetricKey, rx: SymmetricKey) { (self.c, self.tx, self.rx) = (c, tx, rx) }

    func send(_ m: [String: Any]) async throws {
        let b = try AES.GCM.seal(JSONSerialization.data(withJSONObject: m), using: tx, nonce: nonce(nt)); nt += 1
        try await c.frame(b.ciphertext + b.tag)
    }

    func recv() async throws -> [String: Any] {
        let d = try await c.frame(); defer { nr += 1 }
        let m = try AES.GCM.open(.init(nonce: nonce(nr), ciphertext: d.dropLast(16), tag: d.suffix(16)), using: rx)
        return try JSONSerialization.jsonObject(with: m) as? [String: Any] ?? [:]
    }
}

extension NetworkConnection where ApplicationProtocol == TCP {
    func frame() async throws -> Data {
        let n = try await receive(exactly: 4).content.reduce(0) { $0 << 8 | Int($1) }
        guard (1...1 << 26).contains(n) else { throw URLError(.cannotParseResponse) }
        return try await receive(exactly: n).content
    }
    func frame(_ d: Data) async throws { try await send(withUnsafeBytes(of: UInt32(d.count).bigEndian) { Data($0) } + d) }
}

extension Data {
    var b64: String { base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "") }
}

extension String {
    var unb64: Data {
        let s = replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        return Data(base64Encoded: s + String(repeating: "=", count: (4 - s.count % 4) % 4)) ?? Data()
    }
}

/// Heartbeat reply doubles as Mac status for the phone: battery %, charging, free / total disk (GB).
func macStatus() -> [String: Any] {
    let info = IOPSCopyPowerSourcesInfo().takeRetainedValue()
    let d = (IOPSCopyPowerSourcesList(info).takeRetainedValue() as [CFTypeRef]).first.flatMap { IOPSGetPowerSourceDescription(info, $0)?.takeUnretainedValue() as? [String: Any] }
    let v = try? URL(filePath: "/").resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey, .volumeTotalCapacityKey])
    let free = v?.volumeAvailableCapacityForImportantUsage ?? 0, total = Int64(v?.volumeTotalCapacity ?? 0)
    return ["t": "hb", "bat": d?[kIOPSCurrentCapacityKey] as? Int ?? -1, "chg": d?[kIOPSIsChargingKey] as? Bool ?? false, "free": Int(free / 1_000_000_000), "total": Int(total / 1_000_000_000)]
}

/// Runs `op`, throwing (and cancelling it) after `s` seconds.
func within<T>(_ s: Double, _ op: @escaping () async throws -> T) async throws -> T {
    try await withThrowingTaskGroup(of: T.self) { g in
        g.addTask(operation: op)
        g.addTask { try await Task.sleep(for: .seconds(s)); throw URLError(.timedOut) }
        defer { g.cancelAll() }
        return try await g.next()!
    }
}

func loadKey() -> P256.KeyAgreement.PrivateKey {
    if let d = defaults.data(forKey: "key"), let k = try? P256.KeyAgreement.PrivateKey(rawRepresentation: d) { return k }
    let k = P256.KeyAgreement.PrivateKey(); defaults.set(k.rawRepresentation, forKey: "key"); return k
}

func dh(_ a: P256.KeyAgreement.PrivateKey, _ b: P256.KeyAgreement.PublicKey) throws -> Data {
    try a.sharedSecretFromKeyAgreement(with: b).withUnsafeBytes { Data($0) }
}

func hkdf(_ ikm: Data, _ salt: Data, _ info: String) -> SymmetricKey {
    HKDF<SHA256>.deriveKey(inputKeyMaterial: .init(data: ikm), salt: salt, info: Data(info.utf8), outputByteCount: 32)
}

func nonce(_ n: UInt64) -> AES.GCM.Nonce { try! .init(data: Data(count: 4) + withUnsafeBytes(of: n.bigEndian) { Data($0) }) }

let browsers = ["com.apple.Safari": "URL of front document"].merging(
    ["com.google.Chrome", "com.brave.Browser", "company.thebrowser.Browser", "com.microsoft.edgemac"].map { ($0, "URL of active tab of front window") }) { a, _ in a }

/// <dir>/<name>, numbered if taken. lastPathComponent blocks path traversal.
func freshURL(_ name: String, in dir: URL) -> URL {
    let n = (name as NSString).lastPathComponent as NSString
    try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    var u = dir.appending(path: n as String), i = 1
    while FileManager.default.fileExists(atPath: u.path) { i += 1; u = dir.appending(path: "\(n.deletingPathExtension) \(i)" + (n.pathExtension.isEmpty ? "" : ".\(n.pathExtension)")) }
    return u
}

func notify(_ title: String, _ body: String = "", sub: String = "", id: String = UUID().uuidString, info: [String: Any] = [:], category: String = "", sound: Bool = true) {
    let c = UNMutableNotificationContent()
    (c.title, c.subtitle, c.body, c.userInfo, c.categoryIdentifier) = (title, sub, body, info, category)
    if sound { c.sound = .default }
    center.add(.init(identifier: id, content: c, trigger: nil)) { if let e = $0 { NSLog("eco: notify failed %@", "\(e)") } }
}

func qr(_ s: String) -> NSImage {
    let f = CIFilter.qrCodeGenerator(); f.message = Data(s.utf8)
    let r = NSCIImageRep(ciImage: f.outputImage!.transformed(by: .init(scaleX: 10, y: 10)))
    let i = NSImage(size: r.size); i.addRepresentation(r); return i
}
