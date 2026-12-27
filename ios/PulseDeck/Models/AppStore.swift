import Foundation
import Combine

enum CustomControlTemplates {
    static func wasdMouse() -> [CustomButtonItem] {
        [
            CustomButtonItem(id: "w", label: "W", actionType: .key, value: "w", xFraction: 0.14, yFraction: 0.56, sizeDp: 54),
            CustomButtonItem(id: "a", label: "A", actionType: .key, value: "a", xFraction: 0.08, yFraction: 0.69, sizeDp: 54),
            CustomButtonItem(id: "s", label: "S", actionType: .key, value: "s", xFraction: 0.14, yFraction: 0.80, sizeDp: 54),
            CustomButtonItem(id: "d", label: "D", actionType: .key, value: "d", xFraction: 0.20, yFraction: 0.69, sizeDp: 54),
            CustomButtonItem(id: "shift", label: "SHIFT", actionType: .key, value: "shift", xFraction: 0.09, yFraction: 0.44, sizeDp: 54, isCircle: false),
            CustomButtonItem(id: "space", label: "JUMP", actionType: .key, value: "space", xFraction: 0.82, yFraction: 0.78, sizeDp: 60, isCircle: false),
            CustomButtonItem(id: "lmb", label: "ЛКМ", actionType: .mouse, value: "left", xFraction: 0.86, yFraction: 0.58, sizeDp: 58),
            CustomButtonItem(id: "rmb", label: "ПКМ", actionType: .mouse, value: "right", xFraction: 0.74, yFraction: 0.58, sizeDp: 54),
            CustomButtonItem(id: "e", label: "E", actionType: .key, value: "e", xFraction: 0.84, yFraction: 0.42, sizeDp: 50)
        ]
    }

    static func shooter() -> [CustomButtonItem] {
        [
            CustomButtonItem(id: "w", label: "W", actionType: .key, value: "w", xFraction: 0.14, yFraction: 0.56, sizeDp: 54),
            CustomButtonItem(id: "a", label: "A", actionType: .key, value: "a", xFraction: 0.08, yFraction: 0.69, sizeDp: 54),
            CustomButtonItem(id: "s", label: "S", actionType: .key, value: "s", xFraction: 0.14, yFraction: 0.80, sizeDp: 54),
            CustomButtonItem(id: "d", label: "D", actionType: .key, value: "d", xFraction: 0.20, yFraction: 0.69, sizeDp: 54),
            CustomButtonItem(id: "fire", label: "FIRE", actionType: .mouse, value: "left", xFraction: 0.86, yFraction: 0.56, sizeDp: 68),
            CustomButtonItem(id: "aim", label: "AIM", actionType: .mouse, value: "right", xFraction: 0.73, yFraction: 0.48, sizeDp: 56),
            CustomButtonItem(id: "reload", label: "R", actionType: .key, value: "r", xFraction: 0.76, yFraction: 0.68, sizeDp: 50),
            CustomButtonItem(id: "crouch", label: "CTRL", actionType: .key, value: "ctrl", xFraction: 0.86, yFraction: 0.78, sizeDp: 54, isCircle: false),
            CustomButtonItem(id: "jump", label: "SPC", actionType: .key, value: "space", xFraction: 0.65, yFraction: 0.78, sizeDp: 52, isCircle: false)
        ]
    }
}

@MainActor
final class AppStore: ObservableObject {
    @Published var profiles: [SavedPcProfile] = []
    @Published var customButtons: [CustomButtonItem] = CustomControlTemplates.wasdMouse()
    @Published var checkingIds: Set<UUID> = []
    @Published var wakingIds: Set<UUID> = []
    @Published var localDeviceIp: String?
    @Published var isScanningLan: Bool = false
    @Published var scanProgress: Double = 0
    @Published var discoveredHosts: [DiscoveredHost] = []
    @Published var toastMessage: String?

    private let profilesKey = "pulsedeck_saved_pcs_v1"
    private let buttonsKey = "pulsedeck_custom_buttons_v1"
    private var scanTask: Task<Void, Never>?

    init() {
        load()
        refreshLocalIp()
    }

    func refreshLocalIp() {
        localDeviceIp = NetworkTools.getLocalIpv4Address()
    }

    func showToast(_ message: String) {
        toastMessage = message
        Task { [weak self] in
            try? await Task.sleep(nanoseconds: 2_800_000_000)
            if self?.toastMessage == message {
                self?.toastMessage = nil
            }
        }
    }

    func saveProfile(_ raw: SavedPcProfile) {
        let profile = NetworkValidators.normalize(profile: raw)
        if let idx = profiles.firstIndex(where: { $0.id == profile.id }) {
            profiles[idx] = profile
            showToast("Профиль обновлён")
        } else {
            profiles.insert(profile, at: 0)
            showToast("ПК «\(profile.name)» добавлен")
        }
        persist()
        pingProfile(profile)
    }

    func deleteProfile(_ profile: SavedPcProfile) {
        profiles.removeAll { $0.id == profile.id }
        persist()
        showToast("ПК «\(profile.name)» удалён")
    }

    func markConnected(id: UUID, latencyMs: Int) {
        guard let idx = profiles.firstIndex(where: { $0.id == id }) else { return }
        profiles[idx].lastConnectedAt = Date().timeIntervalSince1970
        if latencyMs > 0 { profiles[idx].lastLatencyMs = latencyMs }
        persist()
    }

    func updateLatency(id: UUID, latencyMs: Int) {
        guard let idx = profiles.firstIndex(where: { $0.id == id }) else { return }
        profiles[idx].lastLatencyMs = latencyMs
        persist()
    }

    func updateEndpoint(id: UUID, ip: String, port: Int, latencyMs: Int) {
        guard let idx = profiles.firstIndex(where: { $0.id == id }) else { return }
        profiles[idx].ipAddress = ip
        profiles[idx].port = port
        profiles[idx].lastLatencyMs = latencyMs
        persist()
    }

    func updateHostIdentity(id: UUID, hostId: String, mac: String, tailscaleIp: String) {
        guard let idx = profiles.firstIndex(where: { $0.id == id }) else { return }
        if !hostId.isEmpty { profiles[idx].hostId = hostId }
        if !mac.isEmpty { profiles[idx].macAddress = mac }
        if !tailscaleIp.isEmpty { profiles[idx].tailscaleIp = tailscaleIp }
        persist()
    }

    func saveCustomButtons(_ items: [CustomButtonItem]) {
        customButtons = items
        if let data = try? JSONEncoder().encode(items) {
            UserDefaults.standard.set(data, forKey: buttonsKey)
        }
    }

    func pingProfile(_ raw: SavedPcProfile) {
        guard !checkingIds.contains(raw.id) else { return }
        let profile = NetworkValidators.normalize(profile: raw)
        if profile != raw, let idx = profiles.firstIndex(where: { $0.id == raw.id }) {
            profiles[idx] = profile
            persist()
        }
        checkingIds.insert(profile.id)
        Task {
            let rtt = await NetworkTools.pingHost(host: profile.ipAddress, port: profile.port, timeoutMs: 1100)
            self.updateLatency(id: profile.id, latencyMs: rtt)
            self.checkingIds.remove(profile.id)
        }
    }

    func pingAllProfiles() {
        for p in profiles { pingProfile(p) }
    }

    func connectWithAutoResolve(_ raw: SavedPcProfile, onReady: @escaping (SavedPcProfile) -> Void) {
        let profile = NetworkValidators.normalize(profile: raw)
        if profile != raw, let idx = profiles.firstIndex(where: { $0.id == raw.id }) {
            profiles[idx] = profile
            persist()
        }
        if profile.useTls {
            onReady(profile)
            return
        }
        checkingIds.insert(profile.id)
        Task {
            defer { self.checkingIds.remove(profile.id) }
            let direct = await NetworkTools.pingHost(host: profile.ipAddress, port: profile.port, timeoutMs: 650)
            if direct > 0 {
                self.updateLatency(id: profile.id, latencyMs: direct)
                var updated = profile
                updated.lastLatencyMs = direct
                onReady(updated)
                return
            }

            if let found = await NetworkTools.findHostByIdentity(hostId: profile.hostId, macAddress: profile.macAddress, timeoutMs: 1100) {
                self.updateEndpoint(id: profile.id, ip: found.ipAddress, port: found.port, latencyMs: found.latencyMs)
                self.updateHostIdentity(id: profile.id, hostId: found.hostId, mac: found.macAddress, tailscaleIp: found.tailscaleIp)
                self.showToast("ПК найден по новому адресу: \(found.ipAddress)")
                var updated = profile
                updated.ipAddress = found.ipAddress
                updated.port = found.port
                if !found.hostId.isEmpty { updated.hostId = found.hostId }
                if !found.macAddress.isEmpty { updated.macAddress = found.macAddress }
                if !found.tailscaleIp.isEmpty { updated.tailscaleIp = found.tailscaleIp }
                updated.lastLatencyMs = found.latencyMs
                onReady(updated)
                return
            }

            if !profile.tailscaleIp.isEmpty && profile.tailscaleIp != profile.ipAddress {
                let tsRtt = await NetworkTools.pingHost(host: profile.tailscaleIp, port: profile.port, timeoutMs: 900)
                if tsRtt > 0 {
                    self.showToast("Подключение через Tailscale: \(profile.tailscaleIp)")
                    var updated = profile
                    updated.ipAddress = profile.tailscaleIp
                    updated.lastLatencyMs = tsRtt
                    onReady(updated)
                    return
                }
            }

            self.updateLatency(id: profile.id, latencyMs: -1)
            onReady(profile)
        }
    }

    func sendWakeOnLan(_ profile: SavedPcProfile) {
        let mac = profile.macAddress.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !mac.isEmpty else {
            showToast("Укажите MAC-адрес в профиле ПК для Wake-on-LAN")
            return
        }
        Task {
            do {
                try await NetworkTools.sendWakeOnLan(macAddress: mac)
                self.showToast("WoL-пакет отправлен на \(profile.name)")
            } catch {
                self.showToast(error.localizedDescription)
            }
        }
    }

    func wakeAndConnect(_ profile: SavedPcProfile, onReady: @escaping (SavedPcProfile) -> Void) {
        let mac = profile.macAddress.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !mac.isEmpty else {
            showToast("Укажите MAC-адрес в профиле ПК для пробуждения (WoL)")
            return
        }
        guard !wakingIds.contains(profile.id) else { return }
        wakingIds.insert(profile.id)
        Task {
            defer { self.wakingIds.remove(profile.id) }
            do {
                try await NetworkTools.sendWakeOnLan(macAddress: mac)
            } catch {
                self.showToast(error.localizedDescription)
                return
            }
            self.showToast("Будим \(profile.name)… ждём запуска Windows")
            let deadline = Date().addingTimeInterval(45)
            var attempt = 0
            while Date() < deadline {
                attempt += 1
                if attempt == 5 {
                    try? await NetworkTools.sendWakeOnLan(macAddress: mac)
                }
                let direct = await NetworkTools.pingHost(host: profile.ipAddress, port: profile.port, timeoutMs: 600)
                if direct > 0 {
                    self.updateLatency(id: profile.id, latencyMs: direct)
                    self.showToast("\(profile.name) в сети — подключаемся!")
                    var updated = profile
                    updated.lastLatencyMs = direct
                    onReady(updated)
                    return
                }
                if !profile.tailscaleIp.isEmpty && profile.tailscaleIp != profile.ipAddress {
                    let tsRtt = await NetworkTools.pingHost(host: profile.tailscaleIp, port: profile.port, timeoutMs: 600)
                    if tsRtt > 0 {
                        self.showToast("\(profile.name) доступен через Tailscale!")
                        var updated = profile
                        updated.ipAddress = profile.tailscaleIp
                        updated.lastLatencyMs = tsRtt
                        onReady(updated)
                        return
                    }
                }
                if let found = await NetworkTools.findHostByIdentity(hostId: profile.hostId, macAddress: mac, timeoutMs: 700) {
                    self.updateEndpoint(id: profile.id, ip: found.ipAddress, port: found.port, latencyMs: found.latencyMs)
                    self.updateHostIdentity(id: profile.id, hostId: found.hostId, mac: found.macAddress, tailscaleIp: found.tailscaleIp)
                    self.showToast("\(profile.name) запустился (\(found.ipAddress))!")
                    var updated = profile
                    updated.ipAddress = found.ipAddress
                    updated.port = found.port
                    updated.lastLatencyMs = found.latencyMs
                    onReady(updated)
                    return
                }
                try? await Task.sleep(nanoseconds: 1_400_000_000)
            }
            self.showToast("ПК не ответил за 45 сек. Проверьте WoL в BIOS и автозапуск хоста.")
        }
    }

    func startLanScan() {
        guard !isScanningLan else { return }
        refreshLocalIp()
        guard localDeviceIp != nil else {
            showToast("Подключитесь к Wi-Fi для сканирования сети")
            return
        }
        discoveredHosts = []
        scanProgress = 0
        isScanningLan = true
        scanTask = Task {
            let results = await NetworkTools.scanLocalNetwork(
                onProgress: { [weak self] p in
                    Task { @MainActor in self?.scanProgress = p }
                },
                onHostFound: { [weak self] host in
                    Task { @MainActor in
                        guard let self else { return }
                        if !self.discoveredHosts.contains(where: { $0.ipAddress == host.ipAddress && $0.port == host.port }) {
                            self.discoveredHosts.append(host)
                            self.discoveredHosts.sort { $0.latencyMs < $1.latencyMs }
                        }
                    }
                }
            )
            self.discoveredHosts = results
            self.scanProgress = 1.0
            self.isScanningLan = false
            if results.isEmpty {
                self.showToast("Хосты PulseDeck (порт 8765) в подсети не найдены")
            }
        }
    }

    func stopLanScan() {
        scanTask?.cancel()
        scanTask = nil
        isScanningLan = false
    }

    func addDiscoveredHost(_ host: DiscoveredHost) {
        if let existing = profiles.first(where: { p in
            (!host.hostId.isEmpty && p.hostId.caseInsensitiveCompare(host.hostId) == .orderedSame) ||
            (!host.macAddress.isEmpty && p.macAddress.caseInsensitiveCompare(host.macAddress) == .orderedSame) ||
            (p.ipAddress == host.ipAddress && p.port == host.port)
        }) {
            updateEndpoint(id: existing.id, ip: host.ipAddress, port: host.port, latencyMs: host.latencyMs)
            updateHostIdentity(id: existing.id, hostId: host.hostId, mac: host.macAddress, tailscaleIp: host.tailscaleIp)
            showToast("Адрес ПК «\(existing.name)» обновлён")
            return
        }
        let suffix = host.ipAddress.split(separator: ".").last.map(String.init) ?? ""
        let profile = SavedPcProfile(
            name: host.name.isEmpty ? "ПК \(suffix)" : host.name,
            ipAddress: host.ipAddress,
            port: host.port,
            macAddress: host.macAddress,
            useTls: false,
            hostId: host.hostId,
            tailscaleIp: host.tailscaleIp,
            lastLatencyMs: host.latencyMs
        )
        saveProfile(profile)
    }

    private func load() {
        if let data = UserDefaults.standard.data(forKey: profilesKey),
           let decoded = try? JSONDecoder().decode([SavedPcProfile].self, from: data) {
            profiles = decoded
        }
        if let bdata = UserDefaults.standard.data(forKey: buttonsKey),
           let bdecoded = try? JSONDecoder().decode([CustomButtonItem].self, from: bdata),
           !bdecoded.isEmpty {
            customButtons = bdecoded
        }
    }

    private func persist() {
        if let data = try? JSONEncoder().encode(profiles) {
            UserDefaults.standard.set(data, forKey: profilesKey)
        }
    }
}
