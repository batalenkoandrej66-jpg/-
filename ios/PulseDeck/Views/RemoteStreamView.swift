import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct RemoteStreamView: View {
    @ObservedObject var vm: SessionViewModel
    @ObservedObject var store: AppStore
    let profile: SavedPcProfile
    let onExit: () -> Void

    @State private var showUnicodeSheet = false
    @State private var unicodeDraft = ""
    @State private var showDocumentPicker = false
    @State private var showShareSheet = false

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()

            switch vm.sessionState {
            case .disconnected, .connecting(let target):
                StreamStatusOverlay(
                    title: "Подключение к \(profile.name)…",
                    subtitle: target,
                    isError: false,
                    onRetry: nil,
                    onExit: onExit
                )

            case .authenticating(let msg):
                StreamStatusOverlay(
                    title: "Авторизация…",
                    subtitle: msg,
                    isError: false,
                    onRetry: nil,
                    onExit: onExit
                )

            case .error(let title, let message):
                StreamStatusOverlay(
                    title: title,
                    subtitle: message,
                    isError: true,
                    onRetry: { vm.retry() },
                    onExit: onExit
                )

            case .streaming(_, _, _, let isH264):
                ZStack {
                    // Video rendering layer (Hardware H.264 AVSampleBufferDisplayLayer or JPEG fallback)
                    Group {
                        if isH264 {
                            H264DisplayView(engine: vm.h264Engine, scaleMode: vm.scaleMode)
                        } else if let img = vm.jpegImage {
                            Image(uiImage: img)
                                .resizable()
                                .aspectRatio(contentMode: vm.scaleMode == .fill ? .fill : .fit)
                        } else {
                            VStack(spacing: 10) {
                                ProgressView().tint(PDTheme.neonCyan)
                                Text("Ожидание первого кадра…")
                                    .font(.system(size: 13))
                                    .foregroundColor(PDTheme.steelMuted)
                            }
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .scaleEffect(vm.zoomScale)
                    .offset(vm.panOffset)
                    .ignoresSafeArea()

                    // Active input overlay
                    switch vm.controlMode {
                    case .touchpad:
                        StarDeskTouchpadOverlay(vm: vm, showButtons: true)
                    case .hybrid:
                        StarDeskTouchpadOverlay(vm: vm, showButtons: false)
                        GamepadOverlay(vm: vm)
                    case .gamepad:
                        GamepadOverlay(vm: vm)
                    case .custom:
                        StarDeskTouchpadOverlay(vm: vm, showButtons: false)
                        CustomControlsOverlay(vm: vm, store: store)
                    case .viewOnly:
                        PinchZoomViewOnlyLayer(vm: vm)
                    }

                    // Isolated telemetry HUD (top-left) — never redraws video/controls
                    VStack {
                        HStack {
                            TelemetryHudOverlay(telemetryStore: vm.telemetryStore)
                            Spacer()
                        }
                        Spacer()
                    }
                    .padding(.leading, 14)
                    .padding(.top, 10)

                    // Optional shortcuts bar / edit layout banner (top-center)
                    if vm.editLayoutMode || vm.showShortcutsBar {
                        VStack {
                            if vm.editLayoutMode {
                                HStack(spacing: 10) {
                                    Text("Перетащите кнопки • тап для настройки")
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundColor(PDTheme.obsidianBg)
                                    Button("Готово") { vm.editLayoutMode = false }
                                        .font(.system(size: 12, weight: .bold))
                                        .foregroundColor(PDTheme.neonCyan)
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 4)
                                        .background(PDTheme.obsidianBg)
                                        .clipShape(Capsule())
                                }
                                .padding(.horizontal, 14)
                                .padding(.vertical, 7)
                                .background(PDTheme.neonAmber)
                                .clipShape(Capsule())
                                .padding(.top, 10)
                            } else if vm.showShortcutsBar {
                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 6) {
                                        ForEach(SystemShortcut.allCases) { sc in
                                            Button(sc.label) { vm.sendShortcut(sc) }
                                                .font(.system(size: 11.5, weight: .bold))
                                                .foregroundColor(PDTheme.iceWhite)
                                                .padding(.horizontal, 10)
                                                .padding(.vertical, 6)
                                                .background(PDTheme.obsidianBgElevated.opacity(0.82))
                                                .overlay(Capsule().stroke(PDTheme.graphiteOutlineGlow, lineWidth: 1))
                                                .clipShape(Capsule())
                                        }
                                    }
                                    .padding(.horizontal, 10)
                                }
                                .padding(.top, 10)
                                .frame(maxWidth: 460)
                            }
                            Spacer()
                        }
                    }

                    // Compact right action rail (56pt wide)
                    HStack {
                        Spacer()
                        VStack(spacing: 10) {
                            RailIconButton(systemName: modeIcon(vm.controlMode), tint: PDTheme.neonCyan, label: "Режим") {
                                cycleControlMode()
                            }
                            RailIconButton(systemName: "keyboard", tint: PDTheme.iceWhite, label: "Текст") {
                                showUnicodeSheet = true
                            }
                            if vm.zoomScale > 1.05 {
                                RailIconButton(systemName: "arrow.down.right.and.arrow.up.left", tint: PDTheme.neonAmber, label: "Сброс зума") {
                                    vm.resetZoom()
                                }
                            }
                            ZStack(alignment: .topTrailing) {
                                RailIconButton(systemName: "slider.horizontal.3", tint: PDTheme.electricLime, label: "Инструменты") {
                                    withAnimation(.easeOut(duration: 0.2)) { vm.drawerOpen = true }
                                }
                                if vm.unreadChatCount > 0 {
                                    Text("\(vm.unreadChatCount)")
                                        .font(.system(size: 10, weight: .bold))
                                        .foregroundColor(.white)
                                        .padding(4)
                                        .background(PDTheme.coralError)
                                        .clipShape(Circle())
                                        .offset(x: 2, y: -2)
                                }
                            }
                            Spacer()
                            RailIconButton(systemName: "xmark", tint: PDTheme.coralError, label: "Выйти", action: onExit)
                        }
                        .padding(.vertical, 14)
                        .padding(.trailing, 8)
                        .frame(width: 58)
                    }

                    // Slide-over tools drawer
                    if vm.drawerOpen {
                        StreamToolsDrawer(
                            vm: vm,
                            store: store,
                            onOpenUnicode: {
                                vm.drawerOpen = false
                                showUnicodeSheet = true
                            },
                            onPickUploadFile: { showDocumentPicker = true },
                            onExit: onExit
                        )
                        .transition(.move(edge: .trailing).combined(with: .opacity))
                    }
                }
            }

            // Notice banner
            if let notice = vm.noticeText {
                VStack {
                    Spacer()
                    Text(notice)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(PDTheme.iceWhite)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(PDTheme.graphiteSurfaceBright.opacity(0.95))
                        .overlay(Capsule().stroke(PDTheme.neonCyan.opacity(0.5), lineWidth: 1))
                        .clipShape(Capsule())
                        .padding(.bottom, 22)
                }
                .allowsHitTesting(false)
                .transition(.opacity)
            }
        }
        .statusBarHidden(true)
        .persistentSystemOverlays(.hidden)
        .sheet(isPresented: $showUnicodeSheet) {
            UnicodeTextSheet(
                text: $unicodeDraft,
                onSend: { txt in
                    vm.sendUnicodeText(txt)
                    unicodeDraft = ""
                    showUnicodeSheet = false
                },
                onCancel: { showUnicodeSheet = false }
            )
        }
        .sheet(isPresented: $showDocumentPicker) {
            DocumentPickerView { url in
                vm.uploadFile(url: url)
            }
        }
        .sheet(isPresented: $showShareSheet, onDismiss: {
            vm.downloadShareUrl = nil
        }) {
            if let url = vm.downloadShareUrl {
                ShareSheetView(items: [url])
            }
        }
        .onChange(of: vm.downloadShareUrl) { newUrl in
            if newUrl != nil { showShareSheet = true }
        }
        .alert(
            "Подтвердите действие",
            isPresented: Binding(
                get: { vm.confirmSystemAction != nil },
                set: { if !$0 { vm.confirmSystemAction = nil } }
            ),
            presenting: vm.confirmSystemAction
        ) { act in
            Button("Отмена", role: .cancel) { vm.confirmSystemAction = nil }
            Button(act.label, role: .destructive) { vm.confirmPendingSystemAction() }
        } message: { act in
            Text("Выполнить «\(act.label)» на удалённом ПК?")
        }
    }

    private func cycleControlMode() {
        let all = ControlMode.allCases
        if let idx = all.firstIndex(of: vm.controlMode) {
            let next = all[(idx + 1) % all.count]
            vm.controlMode = next
            vm.showNotice("Режим: \(next.displayName)")
        }
    }

    private func modeIcon(_ mode: ControlMode) -> String {
        switch mode {
        case .gamepad: return "gamecontroller.fill"
        case .touchpad: return "cursorarrow.click"
        case .hybrid: return "square.grid.2x2.fill"
        case .custom: return "hand.tap.fill"
        case .viewOnly: return "eye.fill"
        }
    }
}

private struct TelemetryHudOverlay: View {
    @ObservedObject var telemetryStore: TelemetryStore

    var body: some View {
        let t = telemetryStore.telemetry
        let fpsColor: Color = t.fps >= 50 ? PDTheme.electricLime : (t.fps >= 25 ? PDTheme.neonAmber : PDTheme.coralError)
        HStack(spacing: 8) {
            Text("\(t.fps) FPS")
                .foregroundColor(fpsColor)
                .fontWeight(.bold)
            if t.latencyMs > 0 {
                Text("\(t.latencyMs) мс")
                    .foregroundColor(PDTheme.neonCyan)
            }
            Text("\(t.codecLabel)•\(t.transportLabel)")
                .foregroundColor(PDTheme.steelMuted)
            if t.bitrateMbps > 0.1 {
                Text(String(format: "%.1fM", t.bitrateMbps))
                    .foregroundColor(PDTheme.iceWhite)
            }
            if t.lossPercent >= 0.5 {
                Text(String(format: "%.0f%% loss", t.lossPercent))
                    .foregroundColor(PDTheme.coralError)
            }
        }
        .font(.system(size: 11, weight: .semibold, design: .monospaced))
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(PDTheme.obsidianBg.opacity(0.68))
        .overlay(Capsule().stroke(PDTheme.graphiteOutlineGlow.opacity(0.7), lineWidth: 1))
        .clipShape(Capsule())
        .allowsHitTesting(false)
    }
}

private struct PinchZoomViewOnlyLayer: View {
    @ObservedObject var vm: SessionViewModel
    @State private var baseScale: CGFloat = 1.0

    var body: some View {
        Color.clear
            .contentShape(Rectangle())
            .gesture(
                MagnificationGesture()
                    .onChanged { value in
                        vm.setZoomPan(scale: baseScale * value, offset: vm.panOffset)
                    }
                    .onEnded { _ in
                        baseScale = vm.zoomScale
                    }
            )
    }
}

private struct RailIconButton: View {
    let systemName: String
    let tint: Color
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 16, weight: .bold))
                .foregroundColor(tint)
                .frame(width: 44, height: 44)
                .background(PDTheme.obsidianBgElevated.opacity(0.78))
                .overlay(Circle().stroke(tint.opacity(0.4), lineWidth: 1))
                .clipShape(Circle())
        }
        .accessibilityLabel(label)
    }
}

private struct StreamStatusOverlay: View {
    let title: String
    let subtitle: String
    let isError: Bool
    let onRetry: (() -> Void)?
    let onExit: () -> Void

    var body: some View {
        VStack(spacing: 16) {
            if isError {
                Image(systemName: "wifi.exclamationmark")
                    .font(.system(size: 46))
                    .foregroundColor(PDTheme.coralError)
            } else {
                ProgressView()
                    .scaleEffect(1.3)
                    .tint(PDTheme.neonCyan)
            }

            Text(title)
                .font(.system(size: 20, weight: .bold))
                .foregroundColor(PDTheme.iceWhite)
                .multilineTextAlignment(.center)

            Text(subtitle)
                .font(.system(size: 13.5))
                .foregroundColor(PDTheme.steelMuted)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 36)

            HStack(spacing: 12) {
                Button(action: onExit) {
                    Text("Назад")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(PDTheme.iceWhite)
                        .padding(.horizontal, 22)
                        .frame(minHeight: 46)
                        .background(PDTheme.graphiteSurfaceVariant)
                        .clipShape(Capsule())
                }
                if let retry = onRetry {
                    Button(action: retry) {
                        Text("Повторить")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(PDTheme.onNeonCyan)
                            .padding(.horizontal, 22)
                            .frame(minHeight: 46)
                            .background(PDTheme.neonCyan)
                            .clipShape(Capsule())
                    }
                }
            }
            .padding(.top, 6)
        }
        .padding(24)
    }
}

private struct UnicodeTextSheet: View {
    @Binding var text: String
    let onSend: (String) -> Void
    let onCancel: () -> Void

    var body: some View {
        NavigationStack {
            VStack(spacing: 14) {
                TextField("Введите текст на русском или английском…", text: $text, axis: .vertical)
                    .lineLimit(3...6)
                    .padding(12)
                    .background(PDTheme.graphiteSurface)
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(PDTheme.graphiteOutline, lineWidth: 1))
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .foregroundColor(PDTheme.iceWhite)
                Spacer()
            }
            .padding(16)
            .background(PDTheme.obsidianBg)
            .navigationTitle("Отправить текст на ПК")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Отмена", action: onCancel) }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Отправить") {
                        if !text.isEmpty { onSend(text) }
                    }
                    .fontWeight(.bold)
                    .foregroundColor(PDTheme.neonCyan)
                }
            }
        }
        .preferredColorScheme(.dark)
    }
}

private struct DocumentPickerView: UIViewControllerRepresentable {
    let onPick: (URL) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onPick: onPick) }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [UTType.item], asCopy: false)
        picker.delegate = context.coordinator
        picker.allowsMultipleSelection = false
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onPick: (URL) -> Void
        init(onPick: @escaping (URL) -> Void) { self.onPick = onPick }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            if let first = urls.first { onPick(first) }
        }
    }
}

private struct ShareSheetView: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
