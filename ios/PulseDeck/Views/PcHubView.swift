import SwiftUI
import UIKit

struct PcHubView: View {
    @ObservedObject var store: AppStore
    let onConnect: (SavedPcProfile) -> Void

    @State private var showAddSheet = false
    @State private var editingProfile: SavedPcProfile?
    @State private var showScannerSheet = false
    @State private var deleteCandidate: SavedPcProfile?

    var body: some View {
        ZStack {
            PDTheme.obsidianBg.ignoresSafeArea()

            VStack(spacing: 0) {
                ScrollView(showsIndicators: false) {
                    VStack(spacing: 16) {
                        HeroDeckHeader(
                            localIp: store.localDeviceIp,
                            pcCount: store.profiles.count,
                            onAddPc: {
                                editingProfile = nil
                                showAddSheet = true
                            },
                            onScanLan: {
                                showScannerSheet = true
                                store.startLanScan()
                            }
                        )

                        if store.profiles.isEmpty {
                            EmptyPcCard(
                                onAddPc: {
                                    editingProfile = nil
                                    showAddSheet = true
                                },
                                onScanLan: {
                                    showScannerSheet = true
                                    store.startLanScan()
                                }
                            )
                        } else {
                            HStack {
                                Text("МОИ КОМПЬЮТЕРЫ")
                                    .font(.system(size: 11.5, weight: .bold, design: .monospaced))
                                    .foregroundColor(PDTheme.steelMuted)
                                    .tracking(0.8)

                                Spacer()

                                Button {
                                    store.refreshLocalIp()
                                    store.pingAllProfiles()
                                } label: {
                                    HStack(spacing: 5) {
                                        Image(systemName: "arrow.clockwise")
                                            .font(.system(size: 12, weight: .semibold))
                                        Text("Пинг")
                                            .font(.system(size: 12, weight: .semibold))
                                    }
                                    .foregroundColor(PDTheme.neonCyan)
                                    .frame(minHeight: 36)
                                    .padding(.horizontal, 10)
                                }
                            }
                            .padding(.horizontal, 2)

                            LazyVStack(spacing: 12) {
                                ForEach(store.profiles) { profile in
                                    PcProfileCard(
                                        profile: profile,
                                        isChecking: store.checkingIds.contains(profile.id),
                                        isWaking: store.wakingIds.contains(profile.id),
                                        onConnect: {
                                            store.connectWithAutoResolve(profile) { resolved in
                                                onConnect(resolved)
                                            }
                                        },
                                        onWakeAndConnect: {
                                            store.wakeAndConnect(profile) { resolved in
                                                onConnect(resolved)
                                            }
                                        },
                                        onPing: { store.pingProfile(profile) },
                                        onWake: { store.sendWakeOnLan(profile) },
                                        onEdit: {
                                            editingProfile = profile
                                            showAddSheet = true
                                        },
                                        onDelete: {
                                            deleteCandidate = profile
                                        }
                                    )
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 12)
                    .padding(.bottom, 24)
                    .frame(maxWidth: 680)
                    .frame(maxWidth: .infinity)
                }

                // Clean single-tab bottom bar matching the Android "ПК"-only hub
                PcOnlyBottomBar(pcCount: store.profiles.count)
            }

            if let toast = store.toastMessage {
                VStack {
                    Spacer()
                    Text(toast)
                        .font(.system(size: 13, weight: .medium))
                        .foregroundColor(PDTheme.iceWhite)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 11)
                        .background(PDTheme.graphiteSurfaceBright)
                        .overlay(
                            RoundedRectangle(cornerRadius: 12)
                                .stroke(PDTheme.neonCyan.opacity(0.45), lineWidth: 1)
                        )
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                        .padding(.horizontal, 20)
                        .padding(.bottom, 76)
                        .shadow(color: .black.opacity(0.45), radius: 12, y: 4)
                }
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .animation(.easeOut(duration: 0.2), value: store.toastMessage)
            }
        }
        .sheet(isPresented: $showAddSheet) {
            AddEditPcSheet(
                initial: editingProfile,
                onSave: { saved in
                    store.saveProfile(saved)
                    showAddSheet = false
                },
                onCancel: {
                    showAddSheet = false
                }
            )
        }
        .sheet(isPresented: $showScannerSheet, onDismiss: {
            store.stopLanScan()
        }) {
            LanScannerSheet(
                store: store,
                onClose: {
                    store.stopLanScan()
                    showScannerSheet = false
                }
            )
        }
        .alert(
            "Удалить компьютер?",
            isPresented: Binding(
                get: { deleteCandidate != nil },
                set: { if !$0 { deleteCandidate = nil } }
            ),
            presenting: deleteCandidate
        ) { target in
            Button("Отмена", role: .cancel) { deleteCandidate = nil }
            Button("Удалить", role: .destructive) {
                store.deleteProfile(target)
                deleteCandidate = nil
            }
        } message: { target in
            Text("Профиль «\(target.name)» (\(target.displayAddress)) будет удалён с этого iPhone.")
        }
        .onAppear {
            store.refreshLocalIp()
            store.pingAllProfiles()
        }
    }
}

private struct HeroDeckHeader: View {
    let localIp: String?
    let pcCount: Int
    let onAddPc: () -> Void
    let onScanLan: () -> Void

    var body: some View {
        VStack(spacing: 14) {
            HStack(spacing: 8) {
                StatusPill(
                    label: localIp.map { "Wi-Fi: \($0)" } ?? "Нет Wi-Fi",
                    color: localIp != nil ? PDTheme.electricLime : PDTheme.neonAmber
                )
                Spacer()
                StatusPill(
                    label: "\(pcCount) ПК",
                    color: PDTheme.neonCyan
                )
            }

            HStack(alignment: .center, spacing: 14) {
                VStack(alignment: .leading, spacing: 6) {
                    Text("PulseDeck")
                        .font(.system(size: 30, weight: .bold))
                        .foregroundColor(PDTheme.iceWhite)

                    Text("Удалённый рабочий стол и игры по IP")
                        .font(.system(size: 13.5, weight: .medium))
                        .foregroundColor(PDTheme.steelMuted)
                        .fixedSize(horizontal: false, vertical: true)
                }

                Spacer(minLength: 4)

                // App icon art placed cleanly on the right side of the hero card
                Group {
                    if UIImage(named: "HeroIcon") != nil {
                        Image("HeroIcon")
                            .resizable()
                            .scaledToFill()
                    } else {
                        ZStack {
                            LinearGradient(
                                colors: [PDTheme.neonCyanContainer, PDTheme.neonPurpleContainer],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                            Image(systemName: "gamecontroller.fill")
                                .font(.system(size: 34, weight: .semibold))
                                .foregroundColor(PDTheme.neonCyan)
                        }
                    }
                }
                .frame(width: 84, height: 84)
                .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 20, style: .continuous)
                        .stroke(PDTheme.neonCyan.opacity(0.45), lineWidth: 1.5)
                )
                .shadow(color: PDTheme.neonCyan.opacity(0.22), radius: 12, y: 4)
            }

            HStack(spacing: 10) {
                Button(action: onAddPc) {
                    HStack(spacing: 6) {
                        Image(systemName: "plus")
                            .font(.system(size: 14, weight: .bold))
                        Text("Добавить ПК")
                            .font(.system(size: 14, weight: .bold))
                    }
                    .foregroundColor(PDTheme.onNeonCyan)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .background(PDTheme.neonCyan)
                    .clipShape(Capsule())
                }

                Button(action: onScanLan) {
                    HStack(spacing: 6) {
                        Image(systemName: "dot.radiowaves.left.and.right")
                            .font(.system(size: 14, weight: .semibold))
                        Text("Найти в сети")
                            .font(.system(size: 14, weight: .semibold))
                    }
                    .foregroundColor(PDTheme.electricLime)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .background(PDTheme.graphiteSurfaceVariant)
                    .overlay(
                        Capsule()
                            .stroke(PDTheme.electricLime.opacity(0.45), lineWidth: 1)
                    )
                    .clipShape(Capsule())
                }
            }
        }
        .padding(16)
        .background(
            LinearGradient(
                colors: [PDTheme.graphiteSurface, PDTheme.obsidianBgElevated],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
        )
        .overlay(
            RoundedRectangle(cornerRadius: 22, style: .continuous)
                .stroke(PDTheme.graphiteOutlineGlow, lineWidth: 1.2)
        )
        .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
    }
}

private struct EmptyPcCard: View {
    let onAddPc: () -> Void
    let onScanLan: () -> Void

    var body: some View {
        VStack(spacing: 14) {
            Image(systemName: "desktopcomputer")
                .font(.system(size: 40, weight: .light))
                .foregroundColor(PDTheme.neonCyan)
                .padding(16)
                .background(PDTheme.neonCyanContainer.opacity(0.5))
                .clipShape(Circle())

            Text("Пока нет сохранённых ПК")
                .font(.system(size: 18, weight: .bold))
                .foregroundColor(PDTheme.iceWhite)

            Text("Добавьте компьютер вручную по IP (ws://), домену (wss://) или найдите автоматически в локальной Wi-Fi сети.")
                .font(.system(size: 13.5))
                .foregroundColor(PDTheme.steelMuted)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 8)

            HStack(spacing: 10) {
                Button(action: onScanLan) {
                    Text("Автопоиск")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(PDTheme.electricLime)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .background(PDTheme.electricLimeContainer.opacity(0.7))
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                }
                Button(action: onAddPc) {
                    Text("Ввести IP")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(PDTheme.onNeonCyan)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .background(PDTheme.neonCyan)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                }
            }
            .padding(.top, 4)
        }
        .padding(22)
        .frame(maxWidth: .infinity)
        .background(PDTheme.graphiteSurface)
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .stroke(PDTheme.graphiteOutline, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
    }
}

private struct PcProfileCard: View {
    let profile: SavedPcProfile
    let isChecking: Bool
    let isWaking: Bool
    let onConnect: () -> Void
    let onWakeAndConnect: () -> Void
    let onPing: () -> Void
    let onWake: () -> Void
    let onEdit: () -> Void
    let onDelete: () -> Void

    private var isOnline: Bool { profile.lastLatencyMs > 0 }
    private var canWake: Bool { !profile.macAddress.trimmingCharacters(in: .whitespaces).isEmpty && !profile.useTls }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top, spacing: 10) {
                ZStack {
                    RoundedRectangle(cornerRadius: 12)
                        .fill(isOnline ? PDTheme.neonCyanContainer : PDTheme.graphiteSurfaceVariant)
                        .frame(width: 44, height: 44)
                    Image(systemName: isOnline ? "desktopcomputer" : "powerplug")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundColor(isOnline ? PDTheme.neonCyan : PDTheme.steelMuted)
                }

                VStack(alignment: .leading, spacing: 3) {
                    Text(profile.name)
                        .font(.system(size: 17, weight: .bold))
                        .foregroundColor(PDTheme.iceWhite)
                        .lineLimit(1)
                    Text(profile.displayAddress)
                        .font(.system(size: 12.5, weight: .medium, design: .monospaced))
                        .foregroundColor(PDTheme.steelMuted)
                        .lineLimit(1)
                }

                Spacer(minLength: 4)

                if isWaking {
                    StatusPill(label: "Будим…", color: PDTheme.neonAmber, isLoading: true)
                } else if isChecking {
                    StatusPill(label: "Проверка", color: PDTheme.neonCyan, isLoading: true)
                } else if isOnline {
                    StatusPill(label: "\(profile.lastLatencyMs) мс", color: PDTheme.electricLime)
                } else {
                    StatusPill(label: "Офлайн", color: PDTheme.steelMuted)
                }
            }

            // Capability / profile chips
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    MetaChip(
                        text: profile.useTls ? "WSS" : "WS / UDP",
                        color: profile.useTls ? PDTheme.neonPurple : PDTheme.neonCyan
                    )
                    MetaChip(text: profile.defaultControlMode.displayName)
                    MetaChip(text: profile.targetQuality.shortLabel)
                    MetaChip(text: "\(profile.targetFps) FPS", color: PDTheme.electricLime)
                    if !profile.tailscaleIp.isEmpty {
                        MetaChip(text: "Tailscale", color: PDTheme.neonCyan)
                    }
                    if canWake {
                        MetaChip(text: "WoL", color: PDTheme.neonAmber)
                    }
                    if !profile.password.isEmpty {
                        MetaChip(text: "Пароль")
                    }
                }
            }

            HStack(spacing: 8) {
                if !isOnline && canWake {
                    Button(action: onWakeAndConnect) {
                        HStack(spacing: 6) {
                            if isWaking {
                                ProgressView().tint(PDTheme.onNeonCyan).scaleEffect(0.8)
                            } else {
                                Image(systemName: "bolt.fill")
                            }
                            Text(isWaking ? "Ожидание ПК…" : "Разбудить")
                                .font(.system(size: 14, weight: .bold))
                        }
                        .foregroundColor(PDTheme.obsidianBg)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .background(PDTheme.neonAmber)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                    }
                    .disabled(isWaking)
                } else {
                    Button(action: onConnect) {
                        HStack(spacing: 6) {
                            Image(systemName: "play.fill")
                            Text("Подключиться")
                                .font(.system(size: 14, weight: .bold))
                        }
                        .foregroundColor(PDTheme.onNeonCyan)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .background(PDTheme.neonCyan)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                    }
                }

                // Compact secondary actions with 48pt minimum touch target
                Button(action: onPing) {
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundColor(PDTheme.iceWhite)
                        .frame(width: 48, height: 48)
                        .background(PDTheme.graphiteSurfaceVariant)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                }
                .accessibilityLabel("Проверить пинг")

                Menu {
                    if !isOnline && canWake {
                        Button("Подключиться напрямую", action: onConnect)
                    }
                    if canWake {
                        Button("Отправить Wake-on-LAN", action: onWake)
                    }
                    Button("Редактировать", action: onEdit)
                    Button("Удалить", role: .destructive, action: onDelete)
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(PDTheme.iceWhite)
                        .frame(width: 48, height: 48)
                        .background(PDTheme.graphiteSurfaceVariant)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                }
                .accessibilityLabel("Действия")
            }
        }
        .padding(14)
        .background(PDTheme.graphiteSurface)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(isOnline ? PDTheme.neonCyan.opacity(0.32) : PDTheme.graphiteOutline, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}

private struct PcOnlyBottomBar: View {
    let pcCount: Int

    var body: some View {
        HStack {
            Spacer()
            VStack(spacing: 4) {
                HStack(spacing: 6) {
                    Image(systemName: "desktopcomputer")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundColor(PDTheme.neonCyan)
                    Text("ПК")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(PDTheme.neonCyan)
                    if pcCount > 0 {
                        Text("\(pcCount)")
                            .font(.system(size: 10.5, weight: .bold, design: .monospaced))
                            .foregroundColor(PDTheme.onNeonCyan)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 1)
                            .background(PDTheme.neonCyan)
                            .clipShape(Capsule())
                    }
                }
                .padding(.horizontal, 22)
                .padding(.vertical, 8)
                .background(PDTheme.neonCyanContainer)
                .clipShape(Capsule())
            }
            Spacer()
        }
        .padding(.vertical, 10)
        .background(PDTheme.obsidianBgElevated)
        .overlay(
            Rectangle()
                .frame(height: 1)
                .foregroundColor(PDTheme.graphiteOutline),
            alignment: .top
        )
    }
}

// MARK: - Add / Edit PC Sheet
private struct AddEditPcSheet: View {
    let initial: SavedPcProfile?
    let onSave: (SavedPcProfile) -> Void
    let onCancel: () -> Void

    @State private var name: String = ""
    @State private var hostInput: String = ""
    @State private var portText: String = "8765"
    @State private var password: String = ""
    @State private var macAddress: String = ""
    @State private var useTls: Bool = false
    @State private var defaultMode: ControlMode = .gamepad
    @State private var quality: StreamQuality = .balanced
    @State private var targetFps: Int = 120
    @State private var autoWake: Bool = true
    @State private var errorMsg: String?

    private let fpsOptions = [30, 60, 90, 120, 144]

    var body: some View {
        NavigationStack {
            Form {
                Section("Подключение") {
                    TextField("Название ПК (например: Игровой ПК)", text: $name)
                        .foregroundColor(PDTheme.iceWhite)

                    TextField("IP-адрес или домен (192.168.1.10 / wss://…)", text: $hostInput)
                        .keyboardType(.URL)
                        .autocorrectionDisabled(true)
                        .textInputAutocapitalization(.never)
                        .foregroundColor(PDTheme.iceWhite)
                        .onChange(of: hostInput) { newVal in
                            let parsed = NetworkValidators.parseEndpoint(
                                newVal,
                                fallbackPort: Int(portText),
                                fallbackTls: useTls
                            )
                            if useTls != parsed.useTls {
                                useTls = parsed.useTls
                            }
                            if let p = parsed.port, String(p) != portText {
                                portText = String(p)
                            }
                        }

                    // Explicit 2-mode toggle matching Android IP fix (ws:// vs wss://)
                    HStack(spacing: 8) {
                        Button {
                            useTls = false
                            if portText == "443" || portText.isEmpty { portText = "8765" }
                        } label: {
                            Text("Локально (IP / ws://)")
                                .font(.system(size: 12.5, weight: .bold))
                                .foregroundColor(!useTls ? PDTheme.onNeonCyan : PDTheme.steelMuted)
                                .frame(maxWidth: .infinity, minHeight: 42)
                                .background(!useTls ? PDTheme.neonCyan : PDTheme.graphiteSurfaceVariant)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                        }
                        .buttonStyle(.plain)

                        Button {
                            useTls = true
                            if portText == "8765" || portText.isEmpty { portText = "443" }
                        } label: {
                            Text("Интернет (wss://)")
                                .font(.system(size: 12.5, weight: .bold))
                                .foregroundColor(useTls ? PDTheme.obsidianBg : PDTheme.steelMuted)
                                .frame(maxWidth: .infinity, minHeight: 42)
                                .background(useTls ? PDTheme.neonPurple : PDTheme.graphiteSurfaceVariant)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                        }
                        .buttonStyle(.plain)
                    }
                    .listRowInsets(EdgeInsets(top: 8, leading: 12, bottom: 8, trailing: 12))

                    HStack {
                        Text("Порт")
                            .foregroundColor(PDTheme.steelMuted)
                        Spacer()
                        TextField("8765", text: $portText)
                            .keyboardType(.numberPad)
                            .multilineTextAlignment(.trailing)
                            .frame(width: 90)
                            .foregroundColor(PDTheme.iceWhite)
                    }

                    SecureField("Пароль хоста (если задан)", text: $password)
                        .foregroundColor(PDTheme.iceWhite)
                }

                Section("Профиль потока") {
                    Picker("Управление", selection: $defaultMode) {
                        ForEach(ControlMode.allCases) { m in
                            Text(m.displayName).tag(m)
                        }
                    }

                    Picker("Качество", selection: $quality) {
                        ForEach(StreamQuality.allCases) { q in
                            Text(q.menuTitle).tag(q)
                        }
                    }

                    Picker("Целевой FPS", selection: $targetFps) {
                        ForEach(fpsOptions, id: \.self) { f in
                            Text("\(f) FPS").tag(f)
                        }
                    }
                }

                Section("Wake-on-LAN (необязательно)") {
                    TextField("MAC-адрес (AA:BB:CC:DD:EE:FF)", text: $macAddress)
                        .autocorrectionDisabled(true)
                        .textInputAutocapitalization(.characters)
                        .foregroundColor(PDTheme.iceWhite)
                    Toggle("Авто-пробуждение при офлайне", isOn: $autoWake)
                }

                if let err = errorMsg {
                    Section {
                        Text(err)
                            .foregroundColor(PDTheme.coralError)
                            .font(.system(size: 13))
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(PDTheme.obsidianBg)
            .navigationTitle(initial == nil ? "Добавить ПК" : "Редактировать ПК")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Отмена", action: onCancel)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Сохранить") { validateAndSave() }
                        .fontWeight(.bold)
                        .foregroundColor(PDTheme.neonCyan)
                }
            }
        }
        .preferredColorScheme(.dark)
        .onAppear {
            if let p = initial {
                name = p.name
                hostInput = p.ipAddress
                portText = String(p.port)
                password = p.password
                macAddress = p.macAddress
                useTls = p.useTls
                defaultMode = p.defaultControlMode
                quality = p.targetQuality
                targetFps = p.targetFps
                autoWake = p.autoWake
            }
        }
    }

    private func validateAndSave() {
        let parsed = NetworkValidators.parseEndpoint(
            hostInput,
            fallbackPort: Int(portText),
            fallbackTls: useTls
        )
        let host = parsed.host.trimmingCharacters(in: .whitespacesAndNewlines)
        guard NetworkValidators.isValidHost(host) else {
            errorMsg = "Введите корректный IP-адрес или домен."
            return
        }
        guard NetworkValidators.isValidPort(portText), let port = Int(portText.trimmingCharacters(in: .whitespaces)) else {
            errorMsg = "Порт должен быть в диапазоне 1–65535."
            return
        }
        guard NetworkValidators.isValidMac(macAddress) else {
            errorMsg = "Неверный MAC-адрес. Пример: AA:BB:CC:DD:EE:FF"
            return
        }

        let explicitWss = hostInput.lowercased().hasPrefix("wss://") || hostInput.lowercased().hasPrefix("https://")
        let finalTls = (NetworkValidators.isIpv4(host) && !explicitWss) ? false : useTls
        let finalPort = (!finalTls && NetworkValidators.isIpv4(host) && port == 443) ? 8765 : port

        let profile = SavedPcProfile(
            id: initial?.id ?? UUID(),
            name: name.trimmingCharacters(in: .whitespaces).isEmpty ? host : name.trimmingCharacters(in: .whitespaces),
            ipAddress: host,
            port: finalPort,
            macAddress: macAddress.trimmingCharacters(in: .whitespaces),
            password: password,
            defaultControlMode: defaultMode,
            targetQuality: quality,
            targetFps: targetFps,
            useTls: finalTls,
            hostId: initial?.hostId ?? "",
            tailscaleIp: initial?.tailscaleIp ?? "",
            autoWake: autoWake,
            lastConnectedAt: initial?.lastConnectedAt ?? 0,
            lastLatencyMs: initial?.lastLatencyMs ?? -1
        )
        onSave(profile)
    }
}

// MARK: - LAN Scanner Sheet
private struct LanScannerSheet: View {
    @ObservedObject var store: AppStore
    let onClose: () -> Void

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        StatusPill(
                            label: store.localDeviceIp.map { "Wi-Fi: \($0)" } ?? "Нет Wi-Fi",
                            color: store.localDeviceIp != nil ? PDTheme.electricLime : PDTheme.neonAmber
                        )
                        Spacer()
                        if store.isScanningLan {
                            Text("\(Int(store.scanProgress * 100))%")
                                .font(.system(size: 12, weight: .bold, design: .monospaced))
                                .foregroundColor(PDTheme.neonCyan)
                        }
                    }

                    ProgressView(value: store.scanProgress)
                        .tint(PDTheme.neonCyan)

                    HStack(spacing: 10) {
                        Button {
                            if store.isScanningLan { store.stopLanScan() }
                            else { store.startLanScan() }
                        } label: {
                            Text(store.isScanningLan ? "Остановить" : "Сканировать снова")
                                .font(.system(size: 14, weight: .bold))
                                .foregroundColor(store.isScanningLan ? PDTheme.coralError : PDTheme.onNeonCyan)
                                .frame(maxWidth: .infinity, minHeight: 46)
                                .background(store.isScanningLan ? PDTheme.coralErrorContainer : PDTheme.neonCyan)
                                .clipShape(RoundedRectangle(cornerRadius: 12))
                        }
                    }
                }
                .padding(14)
                .background(PDTheme.graphiteSurface)
                .clipShape(RoundedRectangle(cornerRadius: 16))
                .padding(.horizontal, 16)

                if store.discoveredHosts.isEmpty {
                    Spacer()
                    VStack(spacing: 10) {
                        if store.isScanningLan {
                            ProgressView().tint(PDTheme.neonCyan)
                            Text("Ищем хосты PulseDeck (UDP 8766 + TCP 8765)…")
                                .font(.system(size: 13.5))
                                .foregroundColor(PDTheme.steelMuted)
                                .multilineTextAlignment(.center)
                        } else {
                            Image(systemName: "wifi.slash")
                                .font(.system(size: 36))
                                .foregroundColor(PDTheme.steelDim)
                            Text("В вашей сети пока не найдено активных ПК")
                                .font(.system(size: 14))
                                .foregroundColor(PDTheme.steelMuted)
                                .multilineTextAlignment(.center)
                        }
                    }
                    .padding(.horizontal, 28)
                    Spacer()
                } else {
                    List(store.discoveredHosts) { host in
                        HStack(spacing: 12) {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(host.name.isEmpty ? "ПК \(host.ipAddress)" : host.name)
                                    .font(.system(size: 15.5, weight: .bold))
                                    .foregroundColor(PDTheme.iceWhite)
                                Text("\(host.ipAddress):\(host.port) • \(host.latencyMs) мс")
                                    .font(.system(size: 12, design: .monospaced))
                                    .foregroundColor(PDTheme.electricLime)
                            }
                            Spacer()
                            Button("Добавить") {
                                store.addDiscoveredHost(host)
                                onClose()
                            }
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(PDTheme.onNeonCyan)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(PDTheme.neonCyan)
                            .clipShape(Capsule())
                        }
                        .listRowBackground(PDTheme.graphiteSurface)
                    }
                    .scrollContentBackground(.hidden)
                }
            }
            .padding(.top, 12)
            .background(PDTheme.obsidianBg)
            .navigationTitle("Поиск ПК в сети")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Готово", action: onClose)
                        .foregroundColor(PDTheme.neonCyan)
                }
            }
        }
        .preferredColorScheme(.dark)
    }
}
