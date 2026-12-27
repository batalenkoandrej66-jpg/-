import SwiftUI

struct StreamToolsDrawer: View {
    @ObservedObject var vm: SessionViewModel
    @ObservedObject var store: AppStore
    let onOpenUnicode: () -> Void
    let onPickUploadFile: () -> Void
    let onExit: () -> Void

    @State private var chatDraft = ""

    var body: some View {
        ZStack(alignment: .trailing) {
            Color.black.opacity(0.45)
                .ignoresSafeArea()
                .onTapGesture {
                    withAnimation(.easeOut(duration: 0.2)) { vm.drawerOpen = false }
                }

            VStack(spacing: 0) {
                // Header
                HStack(spacing: 10) {
                    Button {
                        withAnimation(.easeOut(duration: 0.2)) { vm.drawerOpen = false }
                    } label: {
                        Image(systemName: "xmark")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundColor(PDTheme.iceWhite)
                            .frame(width: 40, height: 40)
                            .background(PDTheme.graphiteSurfaceVariant)
                            .clipShape(Circle())
                    }

                    Text(vm.drawerTab.label)
                        .font(.system(size: 16.5, weight: .bold))
                        .foregroundColor(PDTheme.iceWhite)

                    Spacer()

                    Button(action: onExit) {
                        Image(systemName: "rectangle.portrait.and.arrow.right")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(PDTheme.coralError)
                            .frame(width: 40, height: 40)
                            .background(PDTheme.coralErrorContainer.opacity(0.8))
                            .clipShape(Circle())
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(PDTheme.obsidianBgElevated)

                // Tab bar
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(ToolsDrawerTab.allCases) { tab in
                            let selected = (vm.drawerTab == tab)
                            Button {
                                vm.selectDrawerTab(tab)
                            } label: {
                                HStack(spacing: 4) {
                                    Text(tab.label)
                                        .font(.system(size: 12.5, weight: .bold))
                                    if tab == .chat && vm.unreadChatCount > 0 {
                                        Text("\(vm.unreadChatCount)")
                                            .font(.system(size: 10, weight: .bold))
                                            .foregroundColor(PDTheme.obsidianBg)
                                            .padding(.horizontal, 5)
                                            .background(PDTheme.coralError)
                                            .clipShape(Capsule())
                                    }
                                }
                                .foregroundColor(selected ? PDTheme.onNeonCyan : PDTheme.steelMuted)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .background(selected ? PDTheme.neonCyan : PDTheme.graphiteSurfaceVariant)
                                .clipShape(Capsule())
                            }
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                }
                .background(PDTheme.graphiteSurface)

                Divider().background(PDTheme.graphiteOutline)

                // Content
                ScrollView(showsIndicators: false) {
                    VStack(alignment: .leading, spacing: 14) {
                        switch vm.drawerTab {
                        case .display:
                            DisplayTabView(vm: vm)
                        case .controls:
                            ControlsTabView(vm: vm, store: store, onOpenUnicode: onOpenUnicode)
                        case .chat:
                            ChatTabView(vm: vm, chatDraft: $chatDraft)
                        case .filesPc:
                            FilesAndPcTabView(vm: vm, onPickUploadFile: onPickUploadFile, onExit: onExit)
                        }
                    }
                    .padding(14)
                }
                .background(PDTheme.obsidianBg)
            }
            .frame(maxWidth: 360)
            .background(PDTheme.obsidianBg)
            .overlay(Rectangle().frame(width: 1).foregroundColor(PDTheme.graphiteOutline), alignment: .leading)
        }
    }
}

// MARK: - Экран Tab
private struct DisplayTabView: View {
    @ObservedObject var vm: SessionViewModel
    private let fpsOptions = [30, 60, 90, 120, 144]

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            // Game & Budget 1-tap presets
            Button {
                vm.applyGameModePreset()
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: "flame.fill")
                        .font(.system(size: 18))
                        .foregroundColor(PDTheme.onNeonCyan)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Игровой режим (CS2 / BeamNG)")
                            .font(.system(size: 13.5, weight: .bold))
                            .foregroundColor(PDTheme.onNeonCyan)
                        Text("120 FPS • H.264 UDP • 22 Мбит/с • FPS-мышь")
                            .font(.system(size: 11))
                            .foregroundColor(PDTheme.onNeonCyan.opacity(0.8))
                    }
                    Spacer()
                }
                .padding(12)
                .background(PDTheme.neonCyan)
                .clipShape(RoundedRectangle(cornerRadius: 12))
            }

            Button {
                vm.applyBudgetModePreset()
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: "speedometer")
                        .font(.system(size: 17))
                        .foregroundColor(PDTheme.electricLime)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Макс. FPS (слабый телефон / ПК)")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(PDTheme.electricLime)
                        Text("60 FPS • 540p • H.264 • 6 Мбит/с")
                            .font(.system(size: 11))
                            .foregroundColor(PDTheme.steelMuted)
                    }
                    Spacer()
                }
                .padding(12)
                .background(PDTheme.electricLimeContainer.opacity(0.65))
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(PDTheme.electricLime.opacity(0.45), lineWidth: 1))
                .clipShape(RoundedRectangle(cornerRadius: 12))
            }

            DrawerCard(title: "Частота кадров (FPS)") {
                HStack(spacing: 6) {
                    ForEach(fpsOptions, id: \.self) { f in
                        ChipButton(label: "\(f)", selected: vm.targetFps == f) {
                            vm.targetFps = f
                            vm.pushConfig()
                        }
                    }
                }
            }

            DrawerCard(title: "Качество потока") {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 95), spacing: 6)], spacing: 6) {
                    ForEach(StreamQuality.allCases) { q in
                        ChipButton(label: q.displayName, selected: vm.quality == q) {
                            vm.quality = q
                            vm.customWidth = q.maxWidth
                            vm.customQuality = q.jpegQuality
                            vm.pushConfig()
                        }
                    }
                }

                if vm.quality == .custom {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Ширина: \(vm.customWidth) px")
                            .font(.system(size: 12, design: .monospaced))
                            .foregroundColor(PDTheme.steelMuted)
                        Slider(
                            value: Binding(
                                get: { Double(vm.customWidth) },
                                set: { vm.customWidth = Int($0) }
                            ),
                            in: 640...3840,
                            step: 64,
                            onEditingChanged: { editing in if !editing { vm.pushConfig() } }
                        )
                        Text("JPEG качество: \(vm.customQuality)%")
                            .font(.system(size: 12, design: .monospaced))
                            .foregroundColor(PDTheme.steelMuted)
                        Slider(
                            value: Binding(
                                get: { Double(vm.customQuality) },
                                set: { vm.customQuality = Int($0) }
                            ),
                            in: 40...95,
                            step: 1,
                            onEditingChanged: { editing in if !editing { vm.pushConfig() } }
                        )
                    }
                    .padding(.top, 6)
                }
            }

            DrawerCard(title: "Кодек и транспорт") {
                HStack(spacing: 8) {
                    MetaChip(text: vm.activeCodecLabel, color: PDTheme.neonCyan)
                    MetaChip(text: vm.activeTransportLabel, color: PDTheme.electricLime)
                }
                HStack(spacing: 6) {
                    ForEach(VideoCodecMode.allCases) { c in
                        ChipButton(label: c.displayName, selected: vm.codecMode == c) {
                            vm.codecMode = c
                            vm.pushConfig()
                        }
                    }
                }
                HStack(spacing: 6) {
                    ForEach(TransportMode.allCases) { t in
                        ChipButton(label: t.displayName, selected: vm.transportMode == t) {
                            vm.transportMode = t
                            vm.pushConfig()
                        }
                    }
                }
                VStack(alignment: .leading, spacing: 4) {
                    Text("Битрейт H.264: \(vm.bitrateMbps) Мбит/с")
                        .font(.system(size: 12, design: .monospaced))
                        .foregroundColor(PDTheme.steelMuted)
                    Slider(
                        value: Binding(
                            get: { Double(vm.bitrateMbps) },
                            set: { vm.bitrateMbps = Int($0) }
                        ),
                        in: 4...40,
                        step: 1,
                        onEditingChanged: { editing in if !editing { vm.pushConfig() } }
                    )
                }
                Button("Запросить IDR (сброс артефактов)") {
                    vm.requestIdr()
                }
                .font(.system(size: 12.5, weight: .bold))
                .foregroundColor(PDTheme.neonCyan)
                .frame(maxWidth: .infinity, minHeight: 40)
                .background(PDTheme.neonCyanContainer.opacity(0.65))
                .clipShape(RoundedRectangle(cornerRadius: 10))
            }

            DrawerCard(title: "Масштаб экрана") {
                HStack(spacing: 6) {
                    ForEach(ScaleMode.allCases) { s in
                        ChipButton(label: s.displayName, selected: vm.scaleMode == s) {
                            vm.scaleMode = s
                        }
                    }
                }
            }

            if !vm.monitors.isEmpty {
                DrawerCard(title: "Мониторы") {
                    ForEach(vm.monitors) { mon in
                        ChipButton(label: mon.label, selected: vm.activeMonitorIdx == mon.index) {
                            vm.switchMonitor(mon.index)
                        }
                    }
                }
            }

            if !vm.resolutions.isEmpty {
                DrawerCard(title: "Разрешение ПК") {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 6)], spacing: 6) {
                        ForEach(vm.resolutions) { res in
                            ChipButton(label: res.label, selected: false) {
                                vm.setResolution(w: res.width, h: res.height)
                            }
                        }
                    }
                    Button("Восстановить родное") { vm.restoreResolution() }
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundColor(PDTheme.neonAmber)
                        .frame(maxWidth: .infinity, minHeight: 38)
                        .background(PDTheme.graphiteSurfaceVariant)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                }
            }
        }
    }
}

// MARK: - Управление Tab
private struct ControlsTabView: View {
    @ObservedObject var vm: SessionViewModel
    @ObservedObject var store: AppStore
    let onOpenUnicode: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            DrawerCard(title: "Режим управления") {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 95), spacing: 6)], spacing: 6) {
                    ForEach(ControlMode.allCases) { mode in
                        ChipButton(label: mode.displayName, selected: vm.controlMode == mode) {
                            vm.controlMode = mode
                            if mode != .custom { vm.editLayoutMode = false }
                        }
                    }
                }
            }

            DrawerCard(title: "Мышь и масштаб") {
                HStack(spacing: 6) {
                    ForEach(MouseMode.allCases) { mm in
                        ChipButton(label: mm.displayName, selected: vm.mouseMode == mm) {
                            vm.mouseMode = mm
                        }
                    }
                }
                VStack(alignment: .leading, spacing: 4) {
                    Text(String(format: "Чувствительность: %.2fx", vm.mouseSensitivity))
                        .font(.system(size: 12, design: .monospaced))
                        .foregroundColor(PDTheme.steelMuted)
                    Slider(value: $vm.mouseSensitivity, in: 0.4...3.5)
                }
                HStack(spacing: 8) {
                    Button("Сбросить зум") { vm.resetZoom() }
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundColor(PDTheme.iceWhite)
                        .frame(maxWidth: .infinity, minHeight: 40)
                        .background(PDTheme.graphiteSurfaceVariant)
                        .clipShape(RoundedRectangle(cornerRadius: 10))

                    Button("Сброс клавиш") { vm.resetAllInputs() }
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundColor(PDTheme.neonAmber)
                        .frame(maxWidth: .infinity, minHeight: 40)
                        .background(PDTheme.graphiteSurfaceVariant)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                }
            }

            DrawerCard(title: "Свои кнопки") {
                Toggle("Режим редактирования", isOn: $vm.editLayoutMode)
                    .font(.system(size: 13.5))
                    .foregroundColor(PDTheme.iceWhite)
                    .onChange(of: vm.editLayoutMode) { editing in
                        if editing { vm.controlMode = .custom }
                    }
                HStack(spacing: 8) {
                    Button("Шаблон WASD") {
                        store.saveCustomButtons(CustomControlTemplates.wasdMouse())
                        vm.controlMode = .custom
                    }
                    .font(.system(size: 12.5, weight: .bold))
                    .foregroundColor(PDTheme.neonCyan)
                    .frame(maxWidth: .infinity, minHeight: 38)
                    .background(PDTheme.neonCyanContainer.opacity(0.6))
                    .clipShape(RoundedRectangle(cornerRadius: 10))

                    Button("Шаблон Шутер") {
                        store.saveCustomButtons(CustomControlTemplates.shooter())
                        vm.controlMode = .custom
                    }
                    .font(.system(size: 12.5, weight: .bold))
                    .foregroundColor(PDTheme.electricLime)
                    .frame(maxWidth: .infinity, minHeight: 38)
                    .background(PDTheme.electricLimeContainer.opacity(0.6))
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                }
            }

            DrawerCard(title: "Внешний вид оверлея") {
                Toggle("Панель быстрых клавиш", isOn: $vm.showShortcutsBar)
                    .font(.system(size: 13.5))
                    .foregroundColor(PDTheme.iceWhite)

                VStack(alignment: .leading, spacing: 4) {
                    Text("Прозрачность: \(Int(vm.overlayOpacity * 100))%")
                        .font(.system(size: 12, design: .monospaced))
                        .foregroundColor(PDTheme.steelMuted)
                    Slider(value: $vm.overlayOpacity, in: 0.25...1.0)

                    Text("Размер кнопок: \(Int(vm.controlScale * 100))%")
                        .font(.system(size: 12, design: .monospaced))
                        .foregroundColor(PDTheme.steelMuted)
                    Slider(value: $vm.controlScale, in: 0.75...1.35)
                }
            }

            DrawerCard(title: "Быстрые клавиши и ввод текста") {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 6)], spacing: 6) {
                    ForEach(SystemShortcut.allCases) { sc in
                        Button(sc.label) { vm.sendShortcut(sc) }
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(PDTheme.iceWhite)
                            .frame(maxWidth: .infinity, minHeight: 38)
                            .background(PDTheme.graphiteSurfaceVariant)
                            .clipShape(RoundedRectangle(cornerRadius: 9))
                    }
                }
                Button {
                    onOpenUnicode()
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "keyboard")
                        Text("Отправить текст на ПК (Unicode)")
                            .font(.system(size: 13, weight: .bold))
                    }
                    .foregroundColor(PDTheme.onNeonCyan)
                    .frame(maxWidth: .infinity, minHeight: 42)
                    .background(PDTheme.neonCyan)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                }
            }
        }
    }
}

// MARK: - Чат Tab
private struct ChatTabView: View {
    @ObservedObject var vm: SessionViewModel
    @Binding var chatDraft: String

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if vm.chatMessages.isEmpty {
                Text("Здесь можно быстро переписываться с тем, кто сидит за ПК.")
                    .font(.system(size: 13))
                    .foregroundColor(PDTheme.steelMuted)
                    .padding(.vertical, 20)
            } else {
                ForEach(vm.chatMessages) { msg in
                    HStack {
                        if msg.fromPhone { Spacer() }
                        Text(msg.text)
                            .font(.system(size: 13.5))
                            .foregroundColor(msg.fromPhone ? PDTheme.onNeonCyan : PDTheme.iceWhite)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(msg.fromPhone ? PDTheme.neonCyan : PDTheme.graphiteSurfaceVariant)
                            .clipShape(RoundedRectangle(cornerRadius: 12))
                        if !msg.fromPhone { Spacer() }
                    }
                }
            }

            HStack(spacing: 8) {
                TextField("Сообщение на ПК…", text: $chatDraft)
                    .padding(10)
                    .background(PDTheme.graphiteSurfaceVariant)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                    .foregroundColor(PDTheme.iceWhite)

                Button {
                    vm.sendChat(chatDraft)
                    chatDraft = ""
                } label: {
                    Image(systemName: "paperplane.fill")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(PDTheme.onNeonCyan)
                        .frame(width: 44, height: 44)
                        .background(PDTheme.neonCyan)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                }
            }
            .padding(.top, 6)
        }
    }
}

// MARK: - Файлы и ПК Tab
private struct FilesAndPcTabView: View {
    @ObservedObject var vm: SessionViewModel
    let onPickUploadFile: () -> Void
    let onExit: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            DrawerCard(title: "Звук, приватность и ввод") {
                Toggle("Звук с ПК", isOn: Binding(
                    get: { vm.audioEnabled },
                    set: { vm.toggleAudio($0) }
                ))
                .foregroundColor(PDTheme.iceWhite)

                if vm.audioEnabled {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Громкость: \(Int(vm.audioVolume * 100))%")
                            .font(.system(size: 12, design: .monospaced))
                            .foregroundColor(PDTheme.steelMuted)
                        Slider(
                            value: Binding(
                                get: { Double(vm.audioVolume) },
                                set: { vm.setAudioVolume(Float($0)) }
                            ),
                            in: 0...1
                        )
                    }
                }

                Toggle("Чёрный экран (приватность)", isOn: Binding(
                    get: { vm.privacyEnabled },
                    set: { vm.togglePrivacy($0) }
                ))
                .foregroundColor(PDTheme.iceWhite)

                Toggle("Блокировать мышь/клавиатуру ПК", isOn: Binding(
                    get: { vm.inputLocked },
                    set: { vm.toggleInputLock($0) }
                ))
                .foregroundColor(PDTheme.iceWhite)
            }

            DrawerCard(title: "Буфер обмена") {
                HStack(spacing: 8) {
                    Button("Взять с ПК") { vm.requestClipboard() }
                        .font(.system(size: 12.5, weight: .bold))
                        .foregroundColor(PDTheme.neonCyan)
                        .frame(maxWidth: .infinity, minHeight: 40)
                        .background(PDTheme.neonCyanContainer.opacity(0.65))
                        .clipShape(RoundedRectangle(cornerRadius: 10))

                    Button("Вставить на ПК") { vm.pastePhoneClipboardToPc() }
                        .font(.system(size: 12.5, weight: .bold))
                        .foregroundColor(PDTheme.electricLime)
                        .frame(maxWidth: .infinity, minHeight: 40)
                        .background(PDTheme.electricLimeContainer.opacity(0.65))
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                }
            }

            DrawerCard(title: "Файлы (\(vm.remoteFolder))") {
                HStack(spacing: 8) {
                    Button("Загрузить на ПК", action: onPickUploadFile)
                        .font(.system(size: 12.5, weight: .bold))
                        .foregroundColor(PDTheme.onNeonCyan)
                        .frame(maxWidth: .infinity, minHeight: 40)
                        .background(PDTheme.neonCyan)
                        .clipShape(RoundedRectangle(cornerRadius: 10))

                    Button {
                        vm.requestFileList()
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .foregroundColor(PDTheme.iceWhite)
                            .frame(width: 44, height: 40)
                            .background(PDTheme.graphiteSurfaceVariant)
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                    }
                }

                if let prog = vm.fileProgress, prog.active {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("\(prog.isUpload ? "Загрузка" : "Скачивание"): \(prog.fileName)")
                            .font(.system(size: 11.5))
                            .foregroundColor(PDTheme.neonCyan)
                        ProgressView(value: Double(prog.transferredBytes), total: max(1, Double(prog.totalBytes)))
                            .tint(PDTheme.neonCyan)
                    }
                }

                if vm.remoteFiles.isEmpty {
                    Text("Папка на ПК пуста")
                        .font(.system(size: 12.5))
                        .foregroundColor(PDTheme.steelDim)
                } else {
                    ForEach(vm.remoteFiles) { file in
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(file.name)
                                    .font(.system(size: 12.5, weight: .semibold))
                                    .foregroundColor(PDTheme.iceWhite)
                                    .lineLimit(1)
                                Text(file.formattedSize)
                                    .font(.system(size: 11, design: .monospaced))
                                    .foregroundColor(PDTheme.steelMuted)
                            }
                            Spacer()
                            Button {
                                vm.downloadFile(file.name)
                            } label: {
                                Image(systemName: "arrow.down.circle.fill")
                                    .font(.system(size: 20))
                                    .foregroundColor(PDTheme.electricLime)
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }
            }

            DrawerCard(title: "Действия на ПК") {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 125), spacing: 6)], spacing: 6) {
                    ForEach(RemoteSystemAction.allCases) { act in
                        Button(act.label) {
                            vm.triggerSystemAction(act)
                        }
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(act.isDestructive ? PDTheme.coralError : PDTheme.iceWhite)
                        .frame(maxWidth: .infinity, minHeight: 38)
                        .background(act.isDestructive ? PDTheme.coralErrorContainer.opacity(0.7) : PDTheme.graphiteSurfaceVariant)
                        .clipShape(RoundedRectangle(cornerRadius: 9))
                    }
                }
            }

            Button(action: onExit) {
                Text("Отключиться от ПК")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(PDTheme.coralError)
                    .frame(maxWidth: .infinity, minHeight: 46)
                    .background(PDTheme.coralErrorContainer)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
            }
        }
    }
}

// MARK: - Small Drawer Helpers
private struct DrawerCard<Content: View>: View {
    let title: String
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title.uppercased())
                .font(.system(size: 10.5, weight: .bold, design: .monospaced))
                .foregroundColor(PDTheme.steelMuted)
            content()
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(PDTheme.graphiteSurface)
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(PDTheme.graphiteOutline, lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }
}

private struct ChipButton: View {
    let label: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 12, weight: .bold))
                .foregroundColor(selected ? PDTheme.onNeonCyan : PDTheme.steelMuted)
                .lineLimit(1)
                .frame(maxWidth: .infinity, minHeight: 36)
                .padding(.horizontal, 6)
                .background(selected ? PDTheme.neonCyan : PDTheme.graphiteSurfaceVariant)
                .clipShape(RoundedRectangle(cornerRadius: 9))
        }
    }
}
