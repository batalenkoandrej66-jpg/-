import Foundation
import UIKit
import Network

enum WsClientEvent {
    case stateChanged(RemoteSessionState)
    case capabilities(monitorIdx: Int, monitors: [RemoteMonitor], resolutions: [RemoteResolution])
    case hostIdentity(hostId: String, mac: String, tailscaleIp: String)
    case streamInfo(codec: String, encoder: String, transport: String, bitrateMbps: Int, encMs: Int)
    case jpegFrame(UIImage, decodeMs: Int)
    case h264Frame(Data, isKeyframe: Bool, encMs: Int)
    case requestIdr
    case telemetry(StreamTelemetry)
    case clipboard(String)
    case chat(ChatMessage)
    case fileList([RemoteFileEntry], folder: String)
    case fileDownloadReady(name: String, data: Data)
    case fileProgress(FileTransferProgress)
    case audioStatus(enabled: Bool, message: String)
    case privacyStatus(Bool)
    case inputLockStatus(Bool)
    case notice(text: String, ok: Bool)
}

final class PulseDeckWsClient: NSObject, URLSessionWebSocketDelegate {
    private var session: URLSession?
    private var task: URLSessionWebSocketTask?
    private var udpChannel: UdpVideoChannel?
    private let audioPlayer = PcAudioPlayer()
    private let sendQueue = DispatchQueue(label: "com.pulsedeck.ws.send", qos: .userInteractive)
    private let jpegQueue = DispatchQueue(label: "com.pulsedeck.jpeg.decode", qos: .userInteractive)

    var onEvent: ((WsClientEvent) -> Void)?

    private var closedByClient = false
    private var connectedHost = ""
    private var connectedUseTls = false
    private var currentEndpoint = ""
    private var serverName = "PC Host"
    private var remoteWidth = 1280
    private var remoteHeight = 720
    private var isH264Active = false
    private var codecMode: VideoCodecMode = .autoH264
    private var transportMode: TransportMode = .autoUdp
    private var activeCodecLabel = "H264"
    private var activeTransportLabel = "WS"
    private var activeNetworkLabel = "Wi-Fi"

    private var pingTimer: DispatchSourceTimer?
    private var telemetryTimer: DispatchSourceTimer?
    private var pendingPingSentAt: TimeInterval = 0
    private var lastIdrSentAt: TimeInterval = 0
    private var lastMouseAbsAt: TimeInterval = 0
    private var lastMouseRelAt: TimeInterval = 0
    private var pendingRelDx: Float = 0
    private var pendingRelDy: Float = 0
    private let relLock = NSLock()

    private var frameCounter = 0
    private var bytesWindow: Int64 = 0
    private var lastTickAt: TimeInterval = 0
    private var measuredFps = 0
    private var measuredLatencyMs = -1
    private var measuredEncodeMs = 0
    private var measuredDecodeMs = 0
    private var measuredBitrateMbps: Float = 0
    private var measuredLossPct: Float = 0
    private let statsLock = NSLock()

    private var dlFileName = ""
    private var dlExpectedSize: Int64 = 0
    private var dlBuffer = Data()
    private var pendingProfile: SavedPcProfile?

    func setAudioVolume(_ v: Float) { audioPlayer.setVolume(v) }
    func setAudioMuted(_ m: Bool) { audioPlayer.setMuted(m) }

    func notifyH264Rendered(decodeMs: Int, encMs: Int, width: Int, height: Int) {
        statsLock.lock()
        measuredDecodeMs = decodeMs
        if encMs > 0 { measuredEncodeMs = encMs }
        frameCounter += 1
        let switched = !isH264Active
        isH264Active = true
        statsLock.unlock()
        if width > 0 && height > 0 {
            remoteWidth = width
            remoteHeight = height
        }
        if switched {
            onEvent?(.stateChanged(.streaming(serverName: serverName, width: remoteWidth, height: remoteHeight, isH264: true)))
            pushTelemetry()
        }
    }

    func notifyH264Failed(_ reason: String) {
        codecMode = .jpegOnly
        isH264Active = false
        activeCodecLabel = "JPEG"
        onEvent?(.notice(text: "Откат на JPEG (\(reason))", ok: false))
        sendRawJson(["type": "config", "codec": "jpeg_only"], preferUdp: false)
        onEvent?(.stateChanged(.streaming(serverName: serverName, width: remoteWidth, height: remoteHeight, isH264: false)))
        pushTelemetry()
    }

    func connect(profile rawProfile: SavedPcProfile) {
        disconnectInternal()
        closedByClient = false
        let profile = NetworkValidators.normalize(profile: rawProfile)
        pendingProfile = profile
        serverName = profile.name
        connectedHost = profile.ipAddress
        connectedUseTls = profile.useTls
        activeCodecLabel = (codecMode == .jpegOnly) ? "JPEG" : "H264"
        activeTransportLabel = profile.useTls ? "WSS" : "WS"
        activeNetworkLabel = profile.ipAddress.hasPrefix("100.") ? (profile.useTls ? "Tailscale • WSS" : "Tailscale") : (profile.useTls ? "WSS" : "Wi-Fi")

        if profile.ipAddress == "127.0.0.1" || profile.ipAddress.lowercased() == "localhost" {
            onEvent?(.stateChanged(.error(
                title: "Указан локальный адрес iPhone",
                message: "Адрес \(profile.ipAddress) указывает на сам iPhone, а не на ПК.\n\nОткройте PulseDeckHost.exe на компьютере и введите его Wi-Fi IP или ссылку wss://."
            )))
            return
        }

        let scheme = profile.useTls ? "wss" : "ws"
        let portSuffix = (profile.useTls && profile.port == 443) ? "" : ":\(profile.port)"
        let urlStr = "\(scheme)://\(profile.ipAddress)\(portSuffix)/stream"
        currentEndpoint = urlStr
        guard let url = URL(string: urlStr) else {
            onEvent?(.stateChanged(.error(title: "Неверный адрес", message: "Не удалось разобрать \(urlStr)")))
            return
        }

        statsLock.lock()
        frameCounter = 0
        bytesWindow = 0
        measuredFps = 0
        measuredLatencyMs = -1
        measuredEncodeMs = 0
        measuredDecodeMs = 0
        measuredBitrateMbps = 0
        measuredLossPct = 0
        lastTickAt = CFAbsoluteTimeGetCurrent()
        statsLock.unlock()

        onEvent?(.stateChanged(.connecting(profile.displayAddress)))
        pushTelemetry()

        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 8
        cfg.waitsForConnectivity = false
        let sess = URLSession(configuration: cfg, delegate: self, delegateQueue: nil)
        session = sess
        let wsTask = sess.webSocketTask(with: url)
        task = wsTask
        wsTask.resume()
        receiveNext()
    }

    func urlSession(_ session: URLSession, webSocketTask: URLSessionWebSocketTask, didOpenWithProtocol protocol: String?) {
        guard let profile = pendingProfile else { return }
        onEvent?(.stateChanged(.authenticating(connectedUseTls ? "Интернет TLS (wss://)" : "PulseDeck WebSocket")))
        let hello: [String: Any] = [
            "type": "hello",
            "password": profile.password,
            "quality": profile.targetQuality.jpegQuality,
            "max_width": profile.targetQuality.maxWidth,
            "fps": max(15, min(144, profile.targetFps)),
            "auto_quality": profile.targetQuality.isAuto,
            "true_color": false,
            "codec": codecMode.rawValue,
            "transport": connectedUseTls ? TransportMode.wsOnly.rawValue : transportMode.rawValue,
            "bitrate_mbps": 16
        ]
        sendRawJson(hello, preferUdp: false)
        startTimers()
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        stopTimers()
        if closedByClient { return }
        guard let err = error as NSError? else { return }
        let msg = err.localizedDescription
        let friendly: String
        if msg.lowercased().contains("ssl") || msg.lowercased().contains("tls") || err.code == -1200 {
            friendly = "Ошибка TLS (\(currentEndpoint)).\n\nДля подключения по локальному IP выберите режим «Локально (IP / ws://)» с портом 8765."
        } else if err.code == -1004 || msg.lowercased().contains("refused") {
            friendly = "ПК отклонил подключение (\(currentEndpoint)).\n\n1. Убедитесь, что в PulseDeckHost.exe запущен сервер.\n2. Нажмите «Открыть порт в Брандмауэре» на ПК."
        } else if err.code == -1001 || msg.lowercased().contains("timed out") {
            friendly = "Таймаут подключения (\(currentEndpoint)).\n\n• Дома: iPhone и ПК должны быть в одном Wi-Fi (порт TCP \(pendingProfile?.port ?? 8765) открыт).\n• Вне дома: используйте wss:// или Tailscale."
        } else if err.code == -1003 {
            friendly = "Адрес \(connectedHost) не найден (\(currentEndpoint)).\n\nЕсли это Cloudflare Tunnel, проверьте, что туннель на ПК включён."
        } else {
            friendly = "Не удалось подключиться к \(currentEndpoint).\n\nПричина: \(msg)"
        }
        onEvent?(.stateChanged(.error(title: "Нет соединения с ПК", message: friendly)))
    }

    private func receiveNext() {
        task?.receive { [weak self] result in
            guard let self, !self.closedByClient else { return }
            switch result {
            case .success(let message):
                switch message {
                case .string(let text):
                    self.handleJsonText(text)
                case .data(let data):
                    self.handleBinaryFrame(data)
                @unknown default:
                    break
                }
                self.receiveNext()
            case .failure:
                break
            }
        }
    }

    private func handleBinaryFrame(_ data: Data) {
        guard !data.isEmpty else { return }
        statsLock.lock()
        bytesWindow += Int64(data.count)
        statsLock.unlock()

        let first = data[data.startIndex]
        if first == 0x02 {
            audioPlayer.playPacket(data)
            return
        }
        if first == 0x01 && data.count > 11 {
            let flags = data[data.startIndex + 9]
            let encMs = Int(data[data.startIndex + 10])
            let isKey = (flags & 0x01) != 0
            let nal = data.subdata(in: (data.startIndex + 11)..<data.endIndex)
            onEvent?(.h264Frame(nal, isKeyframe: isKey, encMs: encMs))
            sendRawText(#"{"type":"ack"}"#)
            return
        }
        // JPEG frame fallback
        jpegQueue.async { [weak self] in
            guard let self else { return }
            let t0 = CFAbsoluteTimeGetCurrent()
            guard let img = UIImage(data: data) else { return }
            let decMs = max(1, Int((CFAbsoluteTimeGetCurrent() - t0) * 1000.0))
            self.statsLock.lock()
            self.measuredDecodeMs = decMs
            self.frameCounter += 1
            self.isH264Active = false
            self.activeCodecLabel = "JPEG"
            self.statsLock.unlock()
            self.remoteWidth = Int(img.size.width)
            self.remoteHeight = Int(img.size.height)
            self.onEvent?(.jpegFrame(img, decodeMs: decMs))
            self.onEvent?(.stateChanged(.streaming(serverName: self.serverName, width: self.remoteWidth, height: self.remoteHeight, isH264: false)))
            self.sendRawText(#"{"type":"ack"}"#)
        }
    }

    private func handleJsonText(_ text: String) {
        guard let data = text.data(using: .utf8),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = json["type"] as? String else { return }

        switch type {
        case "welcome", "ready":
            serverName = (json["host"] as? String) ?? serverName
            remoteWidth = max(1, (json["width"] as? Int) ?? remoteWidth)
            remoteHeight = max(1, (json["height"] as? Int) ?? remoteHeight)
            let monIdx = (json["monitor_idx"] as? Int) ?? 1
            let monitors = ((json["monitors"] as? [[String: Any]]) ?? []).enumerated().map { idx, m in
                RemoteMonitor(
                    index: (m["index"] as? Int) ?? (idx + 1),
                    name: (m["name"] as? String) ?? "Экран \(idx + 1)",
                    width: (m["width"] as? Int) ?? 1920,
                    height: (m["height"] as? Int) ?? 1080
                )
            }
            let resolutions = ((json["resolutions"] as? [[String: Any]]) ?? []).compactMap { r -> RemoteResolution? in
                guard let w = r["width"] as? Int, let h = r["height"] as? Int, w > 0, h > 0 else { return nil }
                return RemoteResolution(width: w, height: h, label: (r["label"] as? String) ?? "\(w) × \(h)")
            }
            if !monitors.isEmpty || !resolutions.isEmpty {
                onEvent?(.capabilities(monitorIdx: monIdx, monitors: monitors, resolutions: resolutions))
            }
            let hostId = ((json["host_id"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let mac = ((json["mac"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let tsIp = ((json["tailscale_ip"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if !hostId.isEmpty || !mac.isEmpty || !tsIp.isEmpty {
                onEvent?(.hostIdentity(hostId: hostId, mac: mac, tailscaleIp: tsIp))
            }
            let codec = (json["codec"] as? String) ?? "jpeg"
            let encoder = (json["encoder"] as? String) ?? codec
            let transport = (json["transport"] as? String) ?? activeTransportLabel.lowercased()
            let bitrate = (json["bitrate_mbps"] as? Int) ?? 16
            let udpPort = (json["udp_port"] as? Int) ?? 0
            let udpTokenNum = (json["udp_token"] as? NSNumber)?.uint32Value ?? 0
            updateLabels(codec: codec, encoder: encoder, transport: transport)
            isH264Active = (codec == "h264" && codecMode != .jpegOnly)
            onEvent?(.streamInfo(codec: codec, encoder: encoder, transport: transport, bitrateMbps: bitrate, encMs: 0))

            if !connectedUseTls && transportMode == .autoUdp && udpPort > 0 && udpTokenNum != 0 {
                startUdp(host: connectedHost, port: udpPort, token: udpTokenNum)
            }
            onEvent?(.stateChanged(.streaming(serverName: serverName, width: remoteWidth, height: remoteHeight, isH264: isH264Active)))
            pushTelemetry()

        case "stream_info":
            let codec = (json["codec"] as? String) ?? (isH264Active ? "h264" : "jpeg")
            let encoder = (json["encoder"] as? String) ?? codec
            let transport = (json["transport"] as? String) ?? activeTransportLabel.lowercased()
            let bitrate = (json["bitrate_mbps"] as? Int) ?? 16
            let encMs = (json["enc_ms"] as? Int) ?? 0
            if encMs > 0 { statsLock.lock(); measuredEncodeMs = encMs; statsLock.unlock() }
            isH264Active = (codec == "h264" && codecMode != .jpegOnly)
            updateLabels(codec: codec, encoder: encoder, transport: transport)
            onEvent?(.streamInfo(codec: codec, encoder: encoder, transport: transport, bitrateMbps: bitrate, encMs: encMs))
            pushTelemetry()

        case "pong":
            let sent = (json["ts"] as? NSNumber)?.doubleValue ?? (pendingPingSentAt * 1000.0)
            let rtt = max(1, Int(Date().timeIntervalSince1970 * 1000.0 - sent))
            statsLock.lock(); measuredLatencyMs = rtt; statsLock.unlock()
            pushTelemetry()

        case "clipboard_data":
            onEvent?(.clipboard((json["text"] as? String) ?? ""))

        case "chat_msg":
            let msgText = (json["text"] as? String) ?? ""
            if !msgText.isEmpty {
                let ts = (json["ts"] as? Int64) ?? Int64(Date().timeIntervalSince1970 * 1000)
                onEvent?(.chat(ChatMessage(id: UUID().uuidString, fromPhone: false, text: msgText, timestampMs: ts)))
            }

        case "file_list_data":
            let entries = ((json["files"] as? [[String: Any]]) ?? []).map { f in
                RemoteFileEntry(
                    name: (f["name"] as? String) ?? "",
                    sizeBytes: (f["size"] as? NSNumber)?.int64Value ?? 0,
                    modifiedMs: (f["mtime"] as? NSNumber)?.int64Value ?? 0
                )
            }
            onEvent?(.fileList(entries, folder: (json["folder"] as? String) ?? "~/Downloads/PulseDeck"))

        case "file_download_start":
            dlFileName = (json["name"] as? String) ?? "file.bin"
            dlExpectedSize = (json["size"] as? NSNumber)?.int64Value ?? 0
            dlBuffer = Data()
            onEvent?(.fileProgress(FileTransferProgress(fileName: dlFileName, isUpload: false, transferredBytes: 0, totalBytes: dlExpectedSize, active: true)))

        case "file_download_chunk":
            if let b64 = json["data"] as? String, let chunk = Data(base64Encoded: b64) {
                dlBuffer.append(chunk)
                onEvent?(.fileProgress(FileTransferProgress(fileName: dlFileName, isUpload: false, transferredBytes: Int64(dlBuffer.count), totalBytes: max(dlExpectedSize, Int64(dlBuffer.count)), active: true)))
            }

        case "file_download_end":
            let name = dlFileName.isEmpty ? ((json["name"] as? String) ?? "file.bin") : dlFileName
            let out = dlBuffer
            dlBuffer = Data()
            onEvent?(.fileProgress(FileTransferProgress(fileName: name, isUpload: false, transferredBytes: Int64(out.count), totalBytes: dlExpectedSize, active: false)))
            onEvent?(.fileDownloadReady(name: name, data: out))

        case "audio_status":
            onEvent?(.audioStatus(enabled: (json["enabled"] as? Bool) ?? false, message: (json["message"] as? String) ?? ""))

        case "privacy_status":
            onEvent?(.privacyStatus((json["enabled"] as? Bool) ?? false))

        case "input_lock_status":
            onEvent?(.inputLockStatus((json["enabled"] as? Bool) ?? false))

        case "system_notice":
            onEvent?(.notice(text: (json["text"] as? String) ?? "", ok: (json["ok"] as? Bool) ?? true))

        case "error":
            closedByClient = true
            stopTimers()
            onEvent?(.stateChanged(.error(title: "Ошибка хоста", message: (json["message"] as? String) ?? "Неверный пароль или отказ сервера.")))

        default:
            break
        }
    }

    private func startUdp(host: String, port: Int, token: UInt32) {
        udpChannel?.stop()
        let ch = UdpVideoChannel(
            host: host,
            port: port,
            token: token,
            onFrame: { [weak self] data, isH264, isKey, encMs in
                guard let self else { return }
                if isH264 && self.codecMode != .jpegOnly {
                    self.onEvent?(.h264Frame(data, isKeyframe: isKey, encMs: encMs))
                } else {
                    self.jpegQueue.async { [weak self] in
                        guard let self, let img = UIImage(data: data) else { return }
                        self.statsLock.lock()
                        if encMs > 0 { self.measuredEncodeMs = encMs }
                        self.frameCounter += 1
                        self.isH264Active = false
                        self.activeCodecLabel = "JPEG"
                        self.statsLock.unlock()
                        self.onEvent?(.jpegFrame(img, decodeMs: 1))
                        self.onEvent?(.stateChanged(.streaming(serverName: self.serverName, width: Int(img.size.width), height: Int(img.size.height), isH264: false)))
                    }
                }
            },
            onUdpActive: { [weak self] in
                guard let self else { return }
                self.activeTransportLabel = "UDP"
                self.pushTelemetry()
                self.sendRequestIdrThrottled()
            },
            onUdpTimeout: { [weak self] in
                guard let self else { return }
                self.activeTransportLabel = self.connectedUseTls ? "WSS" : "WS"
                self.sendRawText(#"{"type":"udp_fallback"}"#)
                self.pushTelemetry()
            },
            onFrameDropped: { [weak self] wasH264 in
                guard let self, wasH264 else { return }
                self.sendRequestIdrThrottled()
            }
        )
        udpChannel = ch
        ch.start()
    }

    private func updateLabels(codec: String, encoder: String, transport: String) {
        if codec.lowercased() == "h264" {
            if encoder.lowercased() == "nvenc" { activeCodecLabel = "H264 NVENC" }
            else if encoder.lowercased() == "x264" { activeCodecLabel = "H264 x264" }
            else { activeCodecLabel = "H264" }
        } else {
            activeCodecLabel = "JPEG"
        }
        if transport.lowercased() == "udp" {
            activeTransportLabel = "UDP"
        } else {
            activeTransportLabel = connectedUseTls ? "WSS" : "WS"
        }
    }

    // MARK: - Input API
    func sendMouseAbs(normX: Float, normY: Float) {
        let now = CFAbsoluteTimeGetCurrent()
        if now - lastMouseAbsAt < 0.006 { return }
        lastMouseAbsAt = now
        sendRawJson(["type": "mouse_abs", "x": Double(min(1, max(0, normX))), "y": Double(min(1, max(0, normY)))], preferUdp: true)
    }

    func sendMouseRel(dx: Float, dy: Float) {
        let now = CFAbsoluteTimeGetCurrent()
        relLock.lock()
        pendingRelDx += dx
        pendingRelDy += dy
        if now - lastMouseRelAt < 0.004 {
            relLock.unlock()
            return
        }
        lastMouseRelAt = now
        let sx = pendingRelDx
        let sy = pendingRelDy
        pendingRelDx = 0
        pendingRelDy = 0
        relLock.unlock()
        guard sx != 0 || sy != 0 else { return }
        sendRawJson(["type": "mouse_rel", "dx": Double(sx), "dy": Double(sy)], preferUdp: true)
    }

    private func flushRelMouse() {
        relLock.lock()
        let sx = pendingRelDx
        let sy = pendingRelDy
        pendingRelDx = 0
        pendingRelDy = 0
        relLock.unlock()
        if sx != 0 || sy != 0 {
            sendRawJson(["type": "mouse_rel", "dx": Double(sx), "dy": Double(sy)], preferUdp: true)
        }
    }

    func sendMouseButton(_ button: MouseButton, pressed: Bool) {
        flushRelMouse()
        sendRawJson(["type": "mouse_btn", "button": button.rawValue, "pressed": pressed], preferUdp: true)
    }

    func sendMouseClick(_ button: MouseButton) {
        flushRelMouse()
        sendRawJson(["type": "mouse_click", "button": button.rawValue], preferUdp: true)
    }

    func sendMouseScroll(deltaY: Float) {
        sendRawJson(["type": "mouse_scroll", "dy": Double(deltaY)], preferUdp: true)
    }

    func sendKey(_ key: String, pressed: Bool) {
        sendRawJson(["type": "key", "key": key.lowercased(), "pressed": pressed], preferUdp: true)
    }

    func sendShortcut(_ shortcut: SystemShortcut) {
        sendRawJson(["type": "shortcut", "keys": shortcut.keys], preferUdp: false)
    }

    func sendUnicodeText(_ text: String) {
        sendRawJson(["type": "text_unicode", "value": text], preferUdp: false)
    }

    func sendGamepadButton(_ button: GamepadButton, pressed: Bool) {
        sendRawJson(["type": "gp_btn", "button": button.rawValue, "pressed": pressed], preferUdp: true)
    }

    func sendGamepadStick(_ stick: String, x: Float, y: Float) {
        sendRawJson(["type": "gp_stick", "stick": stick, "x": Double(min(1, max(-1, x))), "y": Double(min(1, max(-1, y)))], preferUdp: true)
    }

    func sendGamepadTrigger(_ side: String, value: Float) {
        sendRawJson(["type": "gp_trigger", "side": side, "value": Double(min(1, max(0, value)))], preferUdp: true)
    }

    func sendConfig(
        quality: Int,
        maxWidth: Int,
        fps: Int,
        trueColor: Bool,
        autoQuality: Bool,
        codec: VideoCodecMode,
        transport: TransportMode,
        bitrateMbps: Int
    ) {
        codecMode = codec
        transportMode = transport
        if codec == .jpegOnly {
            isH264Active = false
            activeCodecLabel = "JPEG"
            pushTelemetry()
        }
        sendRawJson([
            "type": "config",
            "quality": max(35, min(95, quality)),
            "max_width": max(640, min(3840, maxWidth)),
            "fps": max(15, min(144, fps)),
            "true_color": trueColor,
            "auto_quality": autoQuality,
            "codec": codec.rawValue,
            "transport": connectedUseTls ? TransportMode.wsOnly.rawValue : transport.rawValue,
            "bitrate_mbps": max(4, min(40, bitrateMbps))
        ], preferUdp: false)
    }

    func sendRequestIdrThrottled() {
        let now = CFAbsoluteTimeGetCurrent()
        if now - lastIdrSentAt < 0.24 { return }
        lastIdrSentAt = now
        onEvent?(.requestIdr)
        sendRawText(#"{"type":"request_idr"}"#)
    }

    func sendSwitchMonitor(_ index: Int) { sendRawJson(["type": "switch_monitor", "index": index], preferUdp: false) }
    func sendSetResolution(width: Int, height: Int) { sendRawJson(["type": "set_resolution", "width": width, "height": height], preferUdp: false) }
    func sendRestoreResolution() { sendRawText(#"{"type":"restore_resolution"}"#) }
    func sendRequestClipboard() { sendRawText(#"{"type":"clipboard_get"}"#) }
    func sendClipboard(_ text: String) { sendRawJson(["type": "clipboard_set", "text": text], preferUdp: false) }
    func sendChat(_ text: String) { sendRawJson(["type": "chat_msg", "text": text, "ts": Int64(Date().timeIntervalSince1970 * 1000)], preferUdp: false) }
    func sendRequestFileList() { sendRawText(#"{"type":"file_list"}"#) }
    func sendRequestFileDownload(_ name: String) { sendRawJson(["type": "file_download_request", "name": name], preferUdp: false) }
    func sendToggleAudio(_ enabled: Bool) { sendRawJson(["type": "audio_toggle", "enabled": enabled], preferUdp: false) }
    func sendTogglePrivacy(_ enabled: Bool) { sendRawJson(["type": "privacy_toggle", "enabled": enabled], preferUdp: false) }
    func sendToggleInputLock(_ enabled: Bool) { sendRawJson(["type": "input_lock_toggle", "enabled": enabled], preferUdp: false) }
    func sendSystemAction(_ action: RemoteSystemAction) { sendRawJson(["type": "system_action", "action": action.rawValue], preferUdp: false) }
    func sendResetAll() { sendRawText(#"{"type":"reset_all"}"#) }

    func uploadFile(fileName: String, data: Data) {
        sendQueue.async { [weak self] in
            guard let self else { return }
            let total = Int64(data.count)
            self.sendRawJson(["type": "file_upload_start", "name": fileName, "size": total], preferUdp: false)
            let chunkSize = 48 * 1024
            var offset = 0
            while offset < data.count && !self.closedByClient {
                let end = min(offset + chunkSize, data.count)
                let slice = data.subdata(in: offset..<end)
                self.sendRawJson([
                    "type": "file_upload_chunk",
                    "name": fileName,
                    "data": slice.base64EncodedString()
                ], preferUdp: false)
                offset = end
                self.onEvent?(.fileProgress(FileTransferProgress(fileName: fileName, isUpload: true, transferredBytes: Int64(offset), totalBytes: total, active: true)))
                Thread.sleep(forTimeInterval: 0.004)
            }
            self.sendRawText(#"{"type":"file_upload_end"}"#)
            self.onEvent?(.fileProgress(FileTransferProgress(fileName: fileName, isUpload: true, transferredBytes: total, totalBytes: total, active: false)))
        }
    }

    private func sendRawJson(_ obj: [String: Any], preferUdp: Bool) {
        guard let jsonData = try? JSONSerialization.data(withJSONObject: obj) else { return }
        if preferUdp, let udp = udpChannel, udp.isAcked, udp.sendInputPacket(jsonData) {
            return
        }
        if let str = String(data: jsonData, encoding: .utf8) {
            sendRawText(str)
        }
    }

    private func sendRawText(_ text: String) {
        guard let ws = task else { return }
        sendQueue.async {
            ws.send(.string(text)) { _ in }
        }
    }

    private func startTimers() {
        stopTimers()
        let pTimer = DispatchSource.makeTimerSource(queue: sendQueue)
        pTimer.schedule(deadline: .now() + 0.5, repeating: 1.0)
        pTimer.setEventHandler { [weak self] in
            guard let self, !self.closedByClient else { return }
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000.0)
            self.pendingPingSentAt = Date().timeIntervalSince1970
            self.sendRawJson(["type": "ping", "ts": nowMs], preferUdp: false)
        }
        pTimer.resume()
        pingTimer = pTimer

        let tTimer = DispatchSource.makeTimerSource(queue: DispatchQueue.global(qos: .utility))
        tTimer.schedule(deadline: .now() + 0.25, repeating: 0.25)
        tTimer.setEventHandler { [weak self] in
            guard let self, !self.closedByClient else { return }
            let now = CFAbsoluteTimeGetCurrent()
            self.statsLock.lock()
            let elapsed = now - self.lastTickAt
            if elapsed >= 1.0 {
                let fps = Int(Double(self.frameCounter) / max(0.001, elapsed))
                self.frameCounter = 0
                var bytes = self.bytesWindow
                self.bytesWindow = 0
                self.lastTickAt = now
                self.measuredFps = fps
                self.statsLock.unlock()

                if let udp = self.udpChannel {
                    let st = udp.consumeStats()
                    bytes += st.bytes
                    self.statsLock.lock()
                    self.measuredLossPct = st.lossPct
                    self.statsLock.unlock()
                    if self.activeTransportLabel == "UDP" {
                        self.sendRawJson(["type": "udp_stats", "loss_pct": Double(st.lossPct)], preferUdp: false)
                    }
                }
                let mbps = Float(bytes * 8) / Float(max(0.001, elapsed) * 1_000_000.0)
                self.statsLock.lock()
                self.measuredBitrateMbps = mbps
                self.statsLock.unlock()
            } else {
                self.statsLock.unlock()
            }
            self.pushTelemetry()
        }
        tTimer.resume()
        telemetryTimer = tTimer
    }

    private func stopTimers() {
        pingTimer?.cancel()
        pingTimer = nil
        telemetryTimer?.cancel()
        telemetryTimer = nil
    }

    private func pushTelemetry() {
        statsLock.lock()
        let tm = StreamTelemetry(
            fps: measuredFps,
            latencyMs: measuredLatencyMs,
            bitrateMbps: measuredBitrateMbps,
            encodeMs: measuredEncodeMs,
            decodeMs: measuredDecodeMs,
            lossPercent: measuredLossPct,
            codecLabel: activeCodecLabel,
            transportLabel: activeTransportLabel,
            networkLabel: activeNetworkLabel,
            remoteWidth: remoteWidth,
            remoteHeight: remoteHeight,
            isH264Active: isH264Active
        )
        statsLock.unlock()
        onEvent?(.telemetry(tm))
    }

    func disconnect() {
        closedByClient = true
        disconnectInternal()
        onEvent?(.stateChanged(.disconnected))
    }

    private func disconnectInternal() {
        stopTimers()
        udpChannel?.stop()
        udpChannel = nil
        audioPlayer.release()
        sendRawText(#"{"type":"reset_all"}"#)
        task?.cancel(with: .normalClosure, reason: nil)
        task = nil
        session?.invalidateAndCancel()
        session = nil
        dlBuffer = Data()
        isH264Active = false
    }
}
