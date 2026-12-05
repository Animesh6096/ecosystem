import SwiftUI

@main struct EcoApp: App {
    @State private var eco = Eco()

    var body: some Scene {
        MenuBarExtra {
            Panel(eco: eco)
        } label: {
            Image(nsImage: menuIcon(on: eco.peer != nil))
        }
        .menuBarExtraStyle(.window)
        Window("Phone Files", id: "files") { FilesView(eco: eco).frame(minWidth: 640, minHeight: 400) }
    }
}

/// The app glyph (icon.svg / ic_devices.xml, 24-unit grid) as an 18pt template image; dimmed when the phone is offline.
func menuIcon(on: Bool) -> NSImage {
    let i = NSImage(size: .init(width: 18, height: 18), flipped: true) { _ in
        let t = NSAffineTransform(); t.scale(by: 0.75); t.translateX(by: 1, yBy: -0.5); t.concat()
        NSColor.black.withAlphaComponent(on ? 1 : 0.4).set()
        let p = NSBezierPath(); (p.lineWidth, p.lineCapStyle, p.lineJoinStyle) = (2, .round, .round)
        p.move(to: .init(x: 16, y: 7.5))
        for (a, b) in [((16, 4), (14, 4)), ((2, 4), (2, 6)), ((2, 14), (4, 14))] { p.appendArc(from: .init(x: a.0, y: a.1), to: .init(x: b.0, y: b.1), radius: 2) }
        p.line(to: .init(x: 11.5, y: 14)); p.move(to: .init(x: 1, y: 17.5)); p.line(to: .init(x: 11.5, y: 17.5)); p.stroke()
        NSBezierPath(roundedRect: .init(x: 13, y: 9, width: 8, height: 12), xRadius: 2, yRadius: 2).fill()
        return true
    }
    i.isTemplate = true
    return i
}

struct CallView: View {
    let eco: Eco
    @State private var hover = false
    @State private var keypad = false

    /// Round in-call toggle, filled while on (like the iPhone call screen).
    private func toggle(_ title: String, _ icon: String, _ on: Bool, _ act: @escaping () -> Void) -> some View {
        Button(title, systemImage: icon, action: act).buttonStyle(.borderless).font(.body).frame(width: 30, height: 30)
            .foregroundStyle(on ? Color.primary : .secondary).background(on ? Color.primary.opacity(0.15) : .clear, in: .circle).help(title)
    }

    var body: some View {
        let name = eco.call ?? ""
        // Mirrors macOS's Continuity call banner: avatar, name, "Mobile", red Decline + green Accept.
        HStack(spacing: 12) {
            Group {
                if let p = eco.callPhoto { Image(nsImage: p).resizable().scaledToFill() }
                else if name.first?.isLetter == true { Text(name.split(separator: " ").prefix(2).compactMap(\.first).map(String.init).joined()).font(.headline) }
                else { Image(systemName: "person.fill").font(.title3) }
            }
            .foregroundStyle(.white).frame(width: 44, height: 44).background(.gray.gradient).clipShape(.circle)
            VStack(alignment: .leading, spacing: 1) {
                Text(name).font(.headline).lineLimit(1)
                Group {
                    if let c = eco.inCall {
                        if c.state == "active" { Text(c.since, style: .timer).monospacedDigit() } else { Text(c.state == "held" ? "On hold" : "Connecting…") }
                    } else { Text("Mobile · \(eco.peer ?? "phone")") }
                }.font(.subheadline).foregroundStyle(.secondary)
            }
            Spacer(minLength: 12)
            if let c = eco.inCall { // in-call controls; the call's audio stays on the phone
                toggle("Mute", "mic.slash.fill", c.muted) { eco.callAction("mute") }
                toggle("Speaker", "speaker.wave.2.fill", c.speaker) { eco.callAction("speaker") }
                toggle("Keypad", "circle.grid.3x3.fill", keypad) { keypad.toggle() }
                    .popover(isPresented: $keypad, arrowEdge: .bottom) { Keypad(eco: eco) }
                if c.hold { toggle("Hold", "pause.fill", c.state == "held") { eco.callAction("hold") } }
                Button("End", systemImage: "phone.down.fill") { eco.callAction("end") }
                    .buttonStyle(.glassProminent).tint(.red).buttonBorderShape(.circle).controlSize(.extraLarge).help("End")
            } else {
                Button("Silence", systemImage: "bell.slash.fill") { eco.callAction("silence") }.buttonStyle(.borderless).foregroundStyle(.secondary).help("Silence")
                ForEach([("Decline", "phone.down.fill", Color.red), ("Accept", "phone.fill", .green)], id: \.0) { title, icon, tint in
                    Button(title, systemImage: icon) { eco.callAction(title == "Accept" ? "answer" : "decline") }
                        .buttonStyle(.glassProminent).tint(tint).buttonBorderShape(.circle).controlSize(.extraLarge).help(title)
                }
            }
        }
        .labelStyle(.iconOnly).padding(12).frame(width: 360).glassEffect(in: .rect(cornerRadius: 22))
        .overlay(alignment: .topLeading) { // macOS-style close button, shown on hover
            if hover { Button { eco.call = nil } label: { Image(systemName: "xmark").font(.caption2.bold()).frame(width: 18, height: 18) }
                .buttonStyle(.glass).buttonBorderShape(.circle).offset(x: -6, y: -6).help("Dismiss") }
        }
        .onHover { hover = $0 }
    }
}

/// DTMF keypad for menus ("press 1 for…"); tones play on the call from the phone.
struct Keypad: View {
    let eco: Eco
    @State private var typed = ""

    var body: some View {
        VStack(spacing: 10) {
            Text(typed.isEmpty ? " " : typed).font(.title3.monospacedDigit()).lineLimit(1).truncationMode(.head)
            LazyVGrid(columns: Array(repeating: GridItem(.fixed(44), spacing: 10), count: 3), spacing: 10) {
                ForEach(Array("123456789*0#").map(String.init), id: \.self) { k in
                    Button(k) { typed += k; eco.callAction("dtmf", key: k) }.font(.title3).frame(width: 44, height: 44)
                        .buttonStyle(.glass).buttonBorderShape(.circle)
                }
            }
        }.padding(14)
    }
}

struct Panel: View {
    let eco: Eco
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack {
                Text("Ecosystem").font(.headline)
                Spacer()
                Circle().fill(eco.peer == nil ? Color.secondary : .green).frame(width: 7, height: 7)
                Text(eco.peer == nil ? "Offline" : "Connected").font(.caption).foregroundStyle(.secondary)
            }

            if let uri = eco.pairURI {
                VStack(spacing: 10) {
                    Image(nsImage: qr(uri)).interpolation(.none).resizable().frame(width: 200, height: 200)
                        .padding(10).background(.white, in: .rect(cornerRadius: 14))
                    Text("Scan with Ecosystem on your phone").font(.callout).foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity)
            } else if let phone = eco.phoneName {
                HStack(spacing: 12) {
                    Image(systemName: "iphone.gen3").font(.title).frame(width: 36)
                        .foregroundStyle(eco.peer == nil ? .secondary : .primary)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(phone).fontWeight(.medium)
                        Group {
                            if let b = eco.battery {
                                HStack(spacing: 6) {
                                    Image(systemName: eco.charging ? "battery.100percent.bolt" : "battery.\(min(100, (b + 12) / 25 * 25))percent")
                                    Text("\(b)%")
                                    Image(systemName: "cellularbars", variableValue: Double(eco.signal) / 4)
                                }
                            } else {
                                Text(eco.peer == nil ? "Waiting for phone…" : "Connected over Wi-Fi")
                            }
                        }
                        .font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button("Phone Files", systemImage: "folder") { openWindow(id: "files"); NSApp.activate() }
                        .labelStyle(.iconOnly).buttonStyle(.glass).disabled(eco.peer == nil).help("Browse your phone's files and copy them to this Mac")
                    Button("Use as Display", systemImage: "display") { eco.toggleDisplay() }
                        .labelStyle(.iconOnly).buttonStyle(.glass).tint(eco.display == nil ? nil : .accentColor).disabled(eco.peer == nil && eco.display == nil)
                        .help(eco.display == nil ? "Use your phone as a second display for this Mac" : "Stop using your phone as a display")
                    Menu {
                        Section("Open an app in its own window") { ForEach(eco.apps, id: \.self) { a in Button(a.n) { eco.mirror(a) } } }
                    } label: { Label("Mirror", systemImage: "rectangle.on.rectangle") } primaryAction: { eco.mirror() }
                        .fixedSize().buttonStyle(.glassProminent).disabled(eco.phoneIP == nil || eco.peer == nil || eco.display != nil) // mirroring turns the phone screen off
                        .help("Show and control your phone in a window (arrow: one app). Drop files on it to send them to Downloads; drop an APK to install it.")
                }
                if !eco.media.title.isEmpty {
                    HStack(spacing: 10) {
                        Image(systemName: "music.note").foregroundStyle(.secondary).frame(width: 36)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(eco.media.title).lineLimit(1)
                            Text(eco.media.artist).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                        }
                        Spacer()
                        ForEach([("prev", "backward.fill"), (eco.media.playing ? "pause" : "play", eco.media.playing ? "pause.fill" : "play.fill"), ("next", "forward.fill")], id: \.0) { cmd, icon in
                            Button { eco.send(["t": "media", "cmd": cmd]) } label: { Image(systemName: icon) }.buttonStyle(.borderless).help(cmd.capitalized)
                        }
                    }
                }
                HStack {
                    Button(eco.ringing ? "Stop" : "Ring", systemImage: eco.ringing ? "bell.slash.fill" : "bell.and.waves.left.and.right") {
                        eco.send(["t": eco.ringing ? "stopring" : "ring"]); eco.ringing.toggle()
                    }
                    .tint(eco.ringing ? .red : nil)
                    Button("Send File", systemImage: "paperplane") { eco.sendFiles() }.help("Or drop files on the menu bar icon")
                    Menu("Camera", systemImage: "camera") {
                        Button("Take Photo", systemImage: "camera") { eco.send(["t": "capture", "mode": "photo"]) }
                        Button("Scan Document", systemImage: "doc.viewfinder") { eco.send(["t": "capture", "mode": "scan"]) }
                    }
                    .help("Use your phone's camera; the result lands on this Mac's clipboard")
                    Button("Open Tab", systemImage: "safari") { eco.openOnPhone() }.disabled(eco.browser == nil)
                        .help(eco.browser.map { "Open the current \($0.localizedName ?? "browser") tab on your phone" } ?? "Use a browser first")
                }
                .buttonStyle(.glass).disabled(eco.peer == nil)
            } else {
                ContentUnavailableView("No phone paired", systemImage: "iphone.gen3",
                                       description: Text("Pair your Android phone to share clipboard, files and more."))
            }

            if eco.notificationsOff {
                HStack {
                    Label("Mac notifications are off", systemImage: "bell.slash").font(.callout).foregroundStyle(.orange)
                    Spacer()
                    Button("Turn On") { NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.Notifications-Settings.extension?id=dev.animesh.eco")!) }
                        .buttonStyle(.glass)
                }
            }

            Divider()
            HStack {
                Button(eco.pairURI == nil ? "Pair Phone…" : "Cancel") { eco.togglePair() }.buttonStyle(.glassProminent)
                if eco.phoneName != nil && eco.pairURI == nil {
                    Button("Forget", role: .destructive) { eco.forget() }.buttonStyle(.glass)
                }
                Spacer()
                Button("Quit") { NSApp.terminate(nil) }.buttonStyle(.glass).keyboardShortcut("q")
            }
        }
        .padding(16)
        .frame(width: 380)
        .onAppear(perform: eco.checkNotifications)
    }
}

/// Finder-style browser for the phone's shared storage. Double-click opens a folder or copies a file to ~/Downloads.
struct FilesView: View {
    let eco: Eco
    @State private var sel = Set<String>()
    static let places = [("Downloads", "Download", "arrow.down.circle"), ("Documents", "Documents", "doc"), ("Camera", "DCIM/Camera", "camera"),
                         ("Screenshots", "Pictures/Screenshots", "camera.viewfinder"), ("WhatsApp", "Android/media/com.whatsapp/WhatsApp/Media", "message"), ("All Files", "", "internaldrive")]

    var body: some View {
        let d = eco.dir
        NavigationSplitView {
            List(Self.places, id: \.1) { name, path, icon in
                Button { eco.ls(path) } label: { Label(name, systemImage: icon) }.buttonStyle(.plain)
            }
            .navigationSplitViewColumnWidth(170)
        } detail: {
            Table(d.items, selection: $sel) {
                TableColumn("Name") { f in Label(f.n, systemImage: f.d ? "folder.fill" : "doc") }
                TableColumn("Size") { f in Text(f.d ? "—" : f.s.formatted(.byteCount(style: .file))).foregroundStyle(.secondary) }.width(80)
                TableColumn("Modified") { f in Text(Date(timeIntervalSince1970: f.m).formatted(date: .abbreviated, time: .shortened)).foregroundStyle(.secondary) }.width(150)
            }
            .contextMenu(forSelectionType: String.self) { ids in
                Button("Copy to Mac", systemImage: "arrow.down.circle") { get(ids) }
            } primaryAction: { ids in
                if ids.count == 1, let f = d.items.first(where: { $0.n == ids.first }), f.d { eco.ls(path(f.n)) } else { get(ids) }
            }
            .overlay {
                if eco.peer == nil { ContentUnavailableView("Phone not connected", systemImage: "iphone.slash") }
                else if !d.error.isEmpty { ContentUnavailableView("Can't show files", systemImage: "folder.badge.questionmark", description: Text(d.error)) }
            }
            .navigationTitle(d.path.isEmpty ? "Phone" : (d.path as NSString).lastPathComponent)
            .toolbar {
                Button("Up", systemImage: "chevron.up") { eco.ls((d.path as NSString).deletingLastPathComponent) }.disabled(d.path.isEmpty)
                Button("Copy to Mac", systemImage: "arrow.down.circle") { get(sel) }.disabled(sel.isEmpty).help("Copies to Downloads")
                Button("Refresh", systemImage: "arrow.clockwise") { eco.ls(d.path) }
            }
        }
        .onAppear { eco.ls(d.path) }
        .onChange(of: d.path) { sel = [] }
    }

    func path(_ n: String) -> String { eco.dir.path.isEmpty ? n : "\(eco.dir.path)/\(n)" }
    func get(_ ids: Set<String>) { for f in eco.dir.items where ids.contains(f.n) && !f.d { eco.send(["t": "get", "path": path(f.n)]) } }
}
