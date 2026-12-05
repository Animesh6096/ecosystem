import AppKit
import CryptoKit
import Network
@preconcurrency import ScreenCaptureKit
import VD
import VideoToolbox

/// Phone as a second display. The phone connects to [port] on its own TCP socket, AES-GCM with a one-time [key]
/// handed over the paired link (nonce = direction byte + counter). It says its landscape pixel size; we then add a
/// virtual monitor (private CGVirtualDisplay) at half that in points (Retina), capture it with ScreenCaptureKit,
/// encode low-latency H.264 and stream it. The phone sends touches back as mouse events. Socket closed = monitor gone.
final class PhoneDisplay: NSObject, SCStreamOutput, @unchecked Sendable {
    let key = SymmetricKey(size: .bits256)
    var onEnd: (() -> Void)?
    private let q = DispatchQueue(label: "eco.display")
    private var listener: NWListener?
    private var conn: NWConnection?
    private var vd: CGVirtualDisplay?
    private var stream: SCStream?
    private var enc: VTCompressionSession?
    private var nt: UInt64 = 0, nr: UInt64 = 0, inflight = 0, needKey = true
    private var w = 0, h = 0
    private var mouseDown = false, lastUp = (t: 0.0, p: CGPoint.zero), clicks = 1

    /// Calls back with the listening port.
    func start(_ ready: @escaping (UInt16) -> Void) throws {
        let p = NWParameters.tcp
        (p.defaultProtocolStack.transportProtocol as? NWProtocolTCP.Options)?.noDelay = true
        let l = try NWListener(using: p, on: .any)
        l.newConnectionHandler = { [weak self] c in
            guard let self, self.conn == nil else { return c.cancel() }
            self.conn = c; c.start(queue: self.q); self.read(c, first: true)
        }
        l.stateUpdateHandler = { if case .ready = $0, let port = l.port?.rawValue { DispatchQueue.main.async { ready(port) } } }
        l.start(queue: q); listener = l
    }

    func stop() { q.async { self.end() } }

    private func end() {
        guard listener != nil else { return }
        listener?.cancel(); listener = nil; conn?.cancel(); conn = nil
        stream?.stopCapture(); stream = nil
        if let e = enc { VTCompressionSessionInvalidate(e) }; enc = nil
        vd = nil // releasing it removes the monitor
        DispatchQueue.main.async { self.onEnd?() }
    }

    private func nonce(_ dir: UInt8, _ n: UInt64) -> AES.GCM.Nonce { try! .init(data: Data([0, 0, 0, dir]) + withUnsafeBytes(of: n.bigEndian) { Data($0) }) }

    private func read(_ c: NWConnection, first: Bool) {
        c.receive(minimumIncompleteLength: 4, maximumLength: 4) { [weak self] d, _, _, err in
            guard let self, let d, d.count == 4, err == nil else { return self?.end() ?? () }
            let n = d.reduce(0) { $0 << 8 | Int($1) }
            guard (17...1 << 16).contains(n) else { return self.end() }
            c.receive(minimumIncompleteLength: n, maximumLength: n) { b, _, _, err in
                // A connection that can't speak our key is a stranger: drop it (and the session).
                guard let b, err == nil, let m = try? AES.GCM.open(.init(nonce: self.nonce(1, self.nr), ciphertext: b.dropLast(16), tag: b.suffix(16)), using: self.key),
                      let j = try? JSONSerialization.jsonObject(with: m) as? [String: Any] else { return self.end() }
                self.nr += 1
                if first { self.begin(w: j["w"] as? Int ?? 0, h: j["h"] as? Int ?? 0) } else { self.input(j) }
                self.read(c, first: false)
            }
        }
    }

    private func send(_ type: UInt8, _ d: Data) {
        guard let c = conn, let b = try? AES.GCM.seal(Data([type]) + d, using: key, nonce: nonce(0, nt)) else { return }
        nt += 1; inflight += 1
        let body = b.ciphertext + b.tag
        c.send(content: withUnsafeBytes(of: UInt32(body.count).bigEndian) { Data($0) } + body, completion: .contentProcessed { [weak self] _ in self?.q.async { self?.inflight -= 1 } })
    }

    // MARK: monitor + capture + encode

    private func begin(w: Int, h: Int) {
        guard w >= 640, h >= 360, w <= 4096, h <= 4096 else { return end() }
        (self.w, self.h) = (w & ~1, h & ~1)
        DispatchQueue.main.async { [self] in
            let d = CGVirtualDisplayDescriptor()
            d.setDispatchQueue(.main)
            d.name = "\(defaults.string(forKey: "phoneName") ?? "Phone") Display"
            (d.maxPixelsWide, d.maxPixelsHigh) = (UInt32(self.w), UInt32(self.h))
            d.sizeInMillimeters = CGSize(width: 150, height: 150.0 * Double(h) / Double(w)) // ~ a 6.7" phone; only sets the reported DPI
            (d.productID, d.vendorID, d.serialNum) = (0xEC0, 0xEC0, 1) // stable: macOS remembers where it sits
            d.terminationHandler = { [weak self] _, _ in self?.stop() }
            let v = CGVirtualDisplay(descriptor: d), s = CGVirtualDisplaySettings()
            s.hiDPI = 1
            s.modes = [CGVirtualDisplayMode(width: UInt(self.w), height: UInt(self.h), refreshRate: 60)]
            guard v.apply(s) else { return self.stop() }
            self.vd = v
            Task { await self.capture(v.displayID) }
        }
    }

    /// Retina mode (half the pixels in points) once macOS lists it, then capture.
    private func capture(_ id: CGDirectDisplayID) async {
        for _ in 0..<20 {
            let opts = [kCGDisplayShowDuplicateLowResolutionModes: true] as CFDictionary
            if let m = (CGDisplayCopyAllDisplayModes(id, opts) as? [CGDisplayMode])?.first(where: { $0.width == w / 2 && $0.pixelWidth == w }) {
                var cfg: CGDisplayConfigRef?
                if CGBeginDisplayConfiguration(&cfg) == .success { CGConfigureDisplayWithDisplayMode(cfg, id, m, nil); CGCompleteDisplayConfiguration(cfg, .forSession) }
                break
            }
            try? await Task.sleep(for: .milliseconds(150))
        }
        for _ in 0..<20 { // the new monitor takes a moment to show up for ScreenCaptureKit
            if let d = try? await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: true).displays.first(where: { $0.displayID == id }) {
                let c = SCStreamConfiguration()
                (c.width, c.height, c.minimumFrameInterval, c.queueDepth, c.showsCursor) = (w, h, CMTime(value: 1, timescale: 60), 4, true)
                c.pixelFormat = kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
                let s = SCStream(filter: SCContentFilter(display: d, excludingWindows: []), configuration: c, delegate: nil)
                do {
                    try s.addStreamOutput(self, type: .screen, sampleHandlerQueue: q)
                    try await s.startCapture()
                    q.async { self.stream = s; self.makeEncoder() }
                } catch { NSLog("eco: display capture %@", "\(error)"); stop() } // usually Screen Recording permission
                return
            }
            try? await Task.sleep(for: .milliseconds(200))
        }
        stop()
    }

    private func makeEncoder() {
        var s: VTCompressionSession?
        VTCompressionSessionCreate(allocator: nil, width: Int32(w), height: Int32(h), codecType: kCMVideoCodecType_H264,
                                   encoderSpecification: [kVTVideoEncoderSpecification_EnableLowLatencyRateControl: true] as CFDictionary,
                                   imageBufferAttributes: nil, compressedDataAllocator: nil, outputCallback: nil, refcon: nil, compressionSessionOut: &s)
        guard let s else { return end() }
        let props: [CFString: Any] = [kVTCompressionPropertyKey_RealTime: true, kVTCompressionPropertyKey_AllowFrameReordering: false,
                                      kVTCompressionPropertyKey_ProfileLevel: kVTProfileLevel_H264_ConstrainedHigh_AutoLevel,
                                      kVTCompressionPropertyKey_AverageBitRate: 16_000_000, kVTCompressionPropertyKey_ExpectedFrameRate: 60]
        props.forEach { VTSessionSetProperty(s, key: $0.key, value: $0.value as CFTypeRef) }
        enc = s
    }

    func stream(_ stream: SCStream, didOutputSampleBuffer sb: CMSampleBuffer, of type: SCStreamOutputType) {
        guard let enc, let px = sb.imageBuffer, inflight < 3, // phone or Wi-Fi behind: skip this frame rather than queue latency
              let info = (CMSampleBufferGetSampleAttachmentsArray(sb, createIfNecessary: false) as? [[SCStreamFrameInfo: Any]])?.first,
              (info[.status] as? Int).flatMap({ SCFrameStatus(rawValue: $0) }) == .complete else { return }
        let opts = needKey ? [kVTEncodeFrameOptionKey_ForceKeyFrame: true] as CFDictionary : nil
        needKey = false
        VTCompressionSessionEncodeFrame(enc, imageBuffer: px, presentationTimeStamp: sb.presentationTimeStamp, duration: .invalid, frameProperties: opts, infoFlagsOut: nil) { [weak self] st, _, out in
            guard st == noErr, let out, let self else { return }
            self.q.async { self.packets(out) }
        }
    }

    /// AVCC → Annex B. Keyframes first send SPS+PPS as a config packet (type 0); frames are type 1.
    private func packets(_ sb: CMSampleBuffer) {
        let start = Data([0, 0, 0, 1])
        let notSync = (CMSampleBufferGetSampleAttachmentsArray(sb, createIfNecessary: false) as? [[CFString: Any]])?.first?[kCMSampleAttachmentKey_NotSync] as? Bool ?? false
        if !notSync, let fd = sb.formatDescription {
            var cfg = Data(), count = 0
            CMVideoFormatDescriptionGetH264ParameterSetAtIndex(fd, parameterSetIndex: 0, parameterSetPointerOut: nil, parameterSetSizeOut: nil, parameterSetCountOut: &count, nalUnitHeaderLengthOut: nil)
            for i in 0..<count {
                var p: UnsafePointer<UInt8>?, n = 0
                CMVideoFormatDescriptionGetH264ParameterSetAtIndex(fd, parameterSetIndex: i, parameterSetPointerOut: &p, parameterSetSizeOut: &n, parameterSetCountOut: nil, nalUnitHeaderLengthOut: nil)
                if let p { cfg += start + Data(bytes: p, count: n) }
            }
            send(0, cfg)
        }
        guard let bb = sb.dataBuffer, let raw = try? bb.dataBytes() else { return }
        var out = Data(capacity: raw.count), i = 0
        while i + 4 <= raw.count {
            let n = raw[raw.startIndex + i ..< raw.startIndex + i + 4].reduce(0) { $0 << 8 | Int($1) }
            out += start + raw[raw.startIndex + i + 4 ..< min(raw.count, i + 4 + n) + raw.startIndex]; i += 4 + n
        }
        send(1, withUnsafeBytes(of: sb.presentationTimeStamp.convertScale(1_000_000, method: .default).value.bigEndian) { Data($0) } + out)
    }

    // MARK: touches → mouse (phone decides tap/drag/scroll/right-click; coordinates are 0…1 of the screen)

    private func input(_ m: [String: Any]) {
        guard let id = vd?.displayID else { return }
        let b = CGDisplayBounds(id), p = CGPoint(x: b.minX + (m["x"] as? Double ?? 0) * b.width, y: b.minY + (m["y"] as? Double ?? 0) * b.height)
        func post(_ t: CGEventType, _ btn: CGMouseButton = .left) {
            let e = CGEvent(mouseEventSource: nil, mouseType: t, mouseCursorPosition: p, mouseButton: btn)
            e?.setIntegerValueField(.mouseEventClickState, value: Int64(clicks)); e?.post(tap: .cghidEventTap)
        }
        switch m["a"] as? String {
        case "down":
            let now = ProcessInfo.processInfo.systemUptime
            clicks = now - lastUp.t < 0.4 && hypot(p.x - lastUp.p.x, p.y - lastUp.p.y) < 12 ? clicks + 1 : 1
            post(.leftMouseDown); mouseDown = true
        case "move": post(mouseDown ? .leftMouseDragged : .mouseMoved)
        case "up": post(.leftMouseUp); mouseDown = false; lastUp = (ProcessInfo.processInfo.systemUptime, p)
        case "right": clicks = 1; post(.rightMouseDown, .right); post(.rightMouseUp, .right)
        case "scroll":
            post(.mouseMoved)
            CGEvent(scrollWheelEvent2Source: nil, units: .pixel, wheelCount: 2, wheel1: Int32((m["dy"] as? Double ?? 0) * b.height),
                    wheel2: Int32((m["dx"] as? Double ?? 0) * b.width), wheel3: 0)?.post(tap: .cghidEventTap)
        default: break
        }
    }
}
