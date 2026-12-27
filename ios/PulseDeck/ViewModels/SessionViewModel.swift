import Foundation
import SwiftUI
import UIKit
import Combine

/// Isolated telemetry observable so 4Hz HUD updates never trigger full video/control redraws.
@MainActor
final class TelemetryStore: ObservableObject {
    @Published var telemetry = StreamTelemetry()
}

@MainActor
final class SessionViewModel: ObservableObject {
    @Published var profile: SavedPcProfile?
    @Published var sessionState: RemoteSessionState = .disconnected
    @Published var jpegImage: UIImage?
    @Published var controlMode: ControlMode = .gamepad
    @Published var mouseMode: MouseMode = .absolute
    @Published var scaleMode: ScaleMode = .fit
    @Published var quality: StreamQuality = .balanced
    @Published var customWidth: Int = 1600
    @Published var customQuality: Int = 72
    @Published var targetFps: Int = 120
    @Published var trueColor: Bool = false
    @Published var codecMode: VideoCodecMode = .autoH264
    @Published var transportMode: TransportMode = .autoUdp
    @Published var bitrateMbps: Int = 16
    @Published var activeCodecLabel: String = "H264"
    @Published var activeTransportLabel: String = "WS"

    @Published var overlayOpacity: Double = 0.72
    @Published var controlScale: Double = 1.0
    @Published var mouseSensitivity: Double = 1.35
    @Published var showShortcutsBar: Bool = false
    @Published var editLayoutMode: Bool = false
    @Published var drawerOpen: Bool = false
    @Published var drawerTab: ToolsDrawerTab = .display

    @Published var zoomScale: CGFloat = 1.0
    @Published var panOffset: CGSize = .zero

    @Published var activeMonitorIdx: Int = 1
    @Published var monitors: [RemoteMonitor] = []
    @Published var resolutions: [RemoteResolution] = []

    @Published var audioEnabled: Bool = false
    @Published var audioVolume: Float = 1.0
    @Published var privacyEnabled: Bool = false
    @Published var inputLocked: Bool = false
    @Published var clipboardText: String = ""
    @Published var chatMessages: [ChatMessage] = []
    @Published var unreadChatCount: Int = 0
    @Published var remoteFiles: [RemoteFileEntry] = []
    @Published var remoteFolder: String = "~/Downloads/PulseDeck"
    @Published var fileProgress: FileTransferProgress?
    @Published var downloadShareUrl: URL?
    @Published var noticeText: String?
    @Published var confirmSystemAction: RemoteSystemAction?

    let telemetryStore = TelemetryStore()
    let h264Engine = H264DisplayEngine()
    private var client: PulseDeckWsClient?
    private weak var appStore: AppStore?

    func startSession(profile: SavedPcProfile, store: AppStore) {
        disconnect()
        self.appStore = store
        self.profile = profile
        self.controlMode = profile.defaultControlMode
        self.quality = profile.targetQuality
        self.customWidth = profile.targetQuality.maxWidth
        self.customQuality = profile.targetQuality.jpegQuality
        self.targetFps = max(15, min(144, profile.targetFps))
        self.mouseMode = .absolute
        self.scaleMode = .fit
        self.zoomScale = 1.0
        self.panOffset = .zero
        self.jpegImage = nil
        self.chatMessages = []
        self.unreadChatCount = 0
        self.remoteFiles = []
        self.audioEnabled = false
        self.privacyEnabled = false
        self.inputLocked = false
        self.drawerOpen = false
        self.editLayoutMode = false
        self.sessionState = .connecting(profile.displayAddress)

        let ws = PulseDeckWsClient()
        h264Engine.reset()
        h264Engine.onFrameRendered = { [weak ws] decMs, encMs, w, h in
            ws?.notifyH264Rendered(decodeMs: decMs, encMs: encMs, width: w, height: h)
        }
        h264Engine.onRequestIdr = { [weak ws] in
            ws?.sendRequestIdrThrottled()
        }
        h264Engine.onFailed = { [weak ws] reason in
            ws?.notifyH264Failed(reason)
        }

        ws.onEvent = { [weak self] event in
            self?.handleEvent(event)
        }
        client = ws
        ws.connect(profile: profile)
    }

    func retry() {
        guard let p = profile, let st = appStore else { return }
        startSession(profile: p, store: st)
    }

    func disconnect() {
        client?.disconnect()
        client = nil
        h264Engine.reset()
        jpegImage = nil
        sessionState = .disconnected
    }

    private func handleEvent(_ event: WsClientEvent) {
        switch event {
        case .h264Frame(let data, let isKey, let encMs):
            h264Engine.submitAnnexB(data, isKeyframe: isKey, encMs: encMs)
            return
        case .requestIdr:
            h264Engine.markAwaitingKeyframe()
            return
        default:
            break
        }

        Task { @MainActor [weak self] in
            guard let self else { return }
            switch event {
            case .stateChanged(let st):
                self.sessionState = st
                if case .streaming = st, let p = self.profile {
                    self.appStore?.markConnected(id: p.id, latencyMs: self.telemetryStore.telemetry.latencyMs)
                }
            case .capabilities(let monIdx, let mons, let ress):
                self.activeMonitorIdx = monIdx
                if !mons.isEmpty { self.monitors = mons }
                if !ress.isEmpty { self.resolutions = ress }
            case .hostIdentity(let hid, let mac, let tsIp):
                if var p = self.profile {
                    if !hid.isEmpty { p.hostId = hid }
                    if !mac.isEmpty { p.macAddress = mac }
                    if !tsIp.isEmpty { p.tailscaleIp = tsIp }
                    self.profile = p
                    self.appStore?.updateHostIdentity(id: p.id, hostId: hid, mac: mac, tailscaleIp: tsIp)
                }
            case .streamInfo(let codec, let encoder, let transport, _, _):
                if codec.lowercased() == "h264" {
                    if encoder.lowercased() == "nvenc" { self.activeCodecLabel = "H264 NVENC" }
                    else if encoder.lowercased() == "x264" { self.activeCodecLabel = "H264 x264" }
                    else { self.activeCodecLabel = "H264" }
                } else {
                    self.activeCodecLabel = "JPEG"
                }
                self.activeTransportLabel = transport.uppercased()
            case .jpegFrame(let img, _):
                self.jpegImage = img
            case .telemetry(let tm):
                self.telemetryStore.telemetry = tm
            case .clipboard(let txt):
                self.clipboardText = txt
                UIPasteboard.general.string = txt
                self.showNotice("Буфер обмена скопирован с ПК")
            case .chat(let msg):
                self.chatMessages.append(msg)
                if !(self.drawerOpen && self.drawerTab == .chat) {
                    self.unreadChatCount += 1
                }
            case .fileList(let files, let folder):
                self.remoteFiles = files
                self.remoteFolder = folder
            case .fileDownloadReady(let name, let data):
                let url = FileManager.default.temporaryDirectory.appendingPathComponent(name)
                try? data.write(to: url)
                self.downloadShareUrl = url
                self.showNotice("Файл загружен: \(name)")
            case .fileProgress(let prog):
                self.fileProgress = prog
            case .audioStatus(let enabled, let msg):
                self.audioEnabled = enabled
                if !msg.isEmpty { self.showNotice(msg) }
            case .privacyStatus(let enabled):
                self.privacyEnabled = enabled
            case .inputLockStatus(let enabled):
                self.inputLocked = enabled
            case .notice(let text, _):
                if !text.isEmpty { self.showNotice(text) }
            case .h264Frame, .requestIdr:
                break
            }
        }
    }

    func showNotice(_ text: String) {
        noticeText = text
        Task { [weak self] in
            try? await Task.sleep(nanoseconds: 2_600_000_000)
            if self?.noticeText == text {
                self?.noticeText = nil
            }
        }
    }

    // MARK: - Presets & Config
    func applyGameModePreset() {
        targetFps = 120
        quality = .performance
        customWidth = StreamQuality.performance.maxWidth
        customQuality = StreamQuality.performance.jpegQuality
        codecMode = .autoH264
        transportMode = .autoUdp
        bitrateMbps = 22
        trueColor = false
        mouseMode = .relative
        pushConfig()
        client?.sendRequestIdrThrottled()
        showNotice("Игровой режим: 120 FPS • H.264 UDP • 22 Мбит/с • FPS-мышь")
    }

    func applyBudgetModePreset() {
        targetFps = 60
        quality = .economy540p
        customWidth = StreamQuality.economy540p.maxWidth
        customQuality = StreamQuality.economy540p.jpegQuality
        codecMode = .autoH264
        transportMode = .autoUdp
        bitrateMbps = 6
        trueColor = false
        pushConfig()
        client?.sendRequestIdrThrottled()
        showNotice("Бюджет-режим: 60 FPS • 540p • H.264 • 6 Мбит/с")
    }

    func pushConfig() {
        let w = (quality == .custom) ? customWidth : quality.maxWidth
        let q = (quality == .custom) ? customQuality : quality.jpegQuality
        client?.sendConfig(
            quality: q,
            maxWidth: w,
            fps: targetFps,
            trueColor: trueColor,
            autoQuality: quality.isAuto,
            codec: codecMode,
            transport: transportMode,
            bitrateMbps: bitrateMbps
        )
    }

    func selectDrawerTab(_ tab: ToolsDrawerTab) {
        drawerTab = tab
        if tab == .chat { unreadChatCount = 0 }
        if tab == .filesPc { client?.sendRequestFileList() }
    }

    func setZoomPan(scale: CGFloat, offset: CGSize) {
        let clamped = min(4.0, max(1.0, scale))
        zoomScale = clamped
        panOffset = (clamped <= 1.01) ? .zero : offset
    }

    func resetZoom() {
        zoomScale = 1.0
        panOffset = .zero
    }

    // MARK: - Forwarding Input Actions
    func sendMouseAbs(normX: Float, normY: Float) { client?.sendMouseAbs(normX: normX, normY: normY) }
    func sendMouseRel(dx: Float, dy: Float) { client?.sendMouseRel(dx: dx, dy: dy) }
    func sendMouseButton(_ btn: MouseButton, pressed: Bool) { client?.sendMouseButton(btn, pressed: pressed) }
    func sendMouseClick(_ btn: MouseButton) { client?.sendMouseClick(btn) }
    func sendMouseScroll(dy: Float) { client?.sendMouseScroll(deltaY: dy) }
    func sendKey(_ key: String, pressed: Bool) { client?.sendKey(key, pressed: pressed) }
    func sendShortcut(_ s: SystemShortcut) { client?.sendShortcut(s) }
    func sendUnicodeText(_ text: String) { client?.sendUnicodeText(text) }
    func sendGamepadButton(_ b: GamepadButton, pressed: Bool) { client?.sendGamepadButton(b, pressed: pressed) }
    func sendGamepadStick(_ stick: String, x: Float, y: Float) { client?.sendGamepadStick(stick, x: x, y: y) }
    func sendGamepadTrigger(_ side: String, value: Float) { client?.sendGamepadTrigger(side, value: value) }
    func requestIdr() { client?.sendRequestIdrThrottled(); showNotice("Запрошен ключевой кадр (IDR)") }
    func switchMonitor(_ idx: Int) { client?.sendSwitchMonitor(idx) }
    func setResolution(w: Int, h: Int) { client?.sendSetResolution(width: w, height: h) }
    func restoreResolution() { client?.sendRestoreResolution() }
    func requestClipboard() { client?.sendRequestClipboard() }
    func pastePhoneClipboardToPc() {
        let txt = UIPasteboard.general.string ?? ""
        if !txt.isEmpty {
            client?.sendClipboard(txt)
            showNotice("Буфер iPhone отправлен на ПК")
        } else {
            showNotice("Буфер обмена iPhone пуст")
        }
    }
    func sendChat(_ text: String) {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty else { return }
        chatMessages.append(ChatMessage(id: UUID().uuidString, fromPhone: true, text: t, timestampMs: Int64(Date().timeIntervalSince1970 * 1000)))
        client?.sendChat(t)
    }
    func requestFileList() { client?.sendRequestFileList() }
    func downloadFile(_ name: String) { client?.sendRequestFileDownload(name) }
    func uploadFile(url: URL) {
        guard url.startAccessingSecurityScopedResource() else { return }
        defer { url.stopAccessingSecurityScopedResource() }
        guard let data = try? Data(contentsOf: url) else {
            showNotice("Не удалось прочитать файл")
            return
        }
        client?.uploadFile(fileName: url.lastPathComponent, data: data)
    }
    func toggleAudio(_ on: Bool) { audioEnabled = on; client?.sendToggleAudio(on) }
    func setAudioVolume(_ v: Float) { audioVolume = v; client?.setAudioVolume(v) }
    func togglePrivacy(_ on: Bool) { client?.sendTogglePrivacy(on) }
    func toggleInputLock(_ on: Bool) { client?.sendToggleInputLock(on) }
    func triggerSystemAction(_ action: RemoteSystemAction) {
        if action.isDestructive {
            confirmSystemAction = action
        } else {
            client?.sendSystemAction(action)
        }
    }
    func confirmPendingSystemAction() {
        if let act = confirmSystemAction {
            confirmSystemAction = nil
            client?.sendSystemAction(act)
        }
    }
    func resetAllInputs() { client?.sendResetAll() }
}
