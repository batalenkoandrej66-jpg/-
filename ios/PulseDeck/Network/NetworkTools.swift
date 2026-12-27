import Foundation
import Darwin

struct ParsedEndpoint {
    let host: String
    let port: Int?
    let useTls: Bool
}

enum NetworkValidators {
    private static let tunnelDomains = [".trycloudflare.com", ".ngrok-free.app", ".ngrok.io", ".loca.lt", ".serveo.net"]

    static func isIpv4(_ host: String) -> Bool {
        let trimmed = host.trimmingCharacters(in: .whitespacesAndNewlines)
        let parts = trimmed.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4 else { return false }
        for part in parts {
            guard !part.isEmpty, part.allSatisfy(\.isNumber), let n = Int(part), (0...255).contains(n) else {
                return false
            }
        }
        return true
    }

    static func isValidHost(_ host: String) -> Bool {
        let trimmed = host.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed.count <= 253 else { return false }
        let allowed = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789._-")
        return trimmed.unicodeScalars.allSatisfy { allowed.contains($0) }
    }

    static func isValidPort(_ portText: String) -> Bool {
        guard let p = Int(portText.trimmingCharacters(in: .whitespacesAndNewlines)) else { return false }
        return (1...65535).contains(p)
    }

    static func isValidMac(_ mac: String) -> Bool {
        let trimmed = mac.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { return true }
        let norm = trimmed.replacingOccurrences(of: "-", with: ":")
        let parts = norm.split(separator: ":", omittingEmptySubsequences: false)
        guard parts.count == 6 else { return false }
        let hexSet = CharacterSet(charactersIn: "0123456789abcdefABCDEF")
        return parts.allSatisfy { $0.count == 2 && $0.unicodeScalars.allSatisfy { hexSet.contains($0) } }
    }

    static func parseEndpoint(_ rawInput: String, fallbackPort: Int? = nil, fallbackTls: Bool = false) -> ParsedEndpoint {
        let trimmed = rawInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let lower = trimmed.lowercased()
        let explicitTls = lower.hasPrefix("wss://") || lower.hasPrefix("https://")
        let explicitPlain = lower.hasPrefix("ws://") || lower.hasPrefix("http://")

        var s = trimmed
        for prefix in ["wss://", "ws://", "https://", "http://"] {
            if s.lowercased().hasPrefix(prefix) {
                s = String(s.dropFirst(prefix.count))
                break
            }
        }
        if let slash = s.firstIndex(of: "/") { s = String(s[..<slash]) }
        if let q = s.firstIndex(of: "?") { s = String(s[..<q]) }
        s = s.trimmingCharacters(in: .whitespacesAndNewlines)

        let colons = s.filter { $0 == ":" }.count
        var hostPart = s
        var portPart = fallbackPort
        let hasExplicitPort = colons == 1
        if hasExplicitPort, let colonIdx = s.firstIndex(of: ":") {
            hostPart = String(s[..<colonIdx]).trimmingCharacters(in: .whitespacesAndNewlines)
            let pDigits = String(s[s.index(after: colonIdx)...]).filter(\.isNumber)
            if let p = Int(pDigits), (1...65535).contains(p) {
                portPart = p
            }
        }

        let isTunnel = tunnelDomains.contains { hostPart.lowercased().hasSuffix($0) }
        let plainIp = isIpv4(hostPart)
        let useTls: Bool
        if explicitTls {
            useTls = true
        } else if explicitPlain {
            useTls = false
        } else if isTunnel {
            useTls = true
        } else if plainIp {
            useTls = false
        } else {
            useTls = fallbackTls
        }

        let finalPort: Int?
        if useTls && !hasExplicitPort && (fallbackPort == nil || fallbackPort == 8765 || fallbackPort == 5900) {
            finalPort = 443
        } else if !useTls && !hasExplicitPort && fallbackPort == 443 {
            finalPort = 8765
        } else {
            finalPort = portPart
        }
        return ParsedEndpoint(host: hostPart, port: finalPort, useTls: useTls)
    }

    static func normalize(profile: SavedPcProfile) -> SavedPcProfile {
        let rawLower = profile.ipAddress.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let explicitWss = rawLower.hasPrefix("wss://") || rawLower.hasPrefix("https://")
        let parsed = parseEndpoint(profile.ipAddress, fallbackPort: profile.port, fallbackTls: profile.useTls)
        let plainIp = isIpv4(parsed.host)
        let fixedTls = (plainIp && !explicitWss) ? false : parsed.useTls
        let fixedPort: Int
        if !fixedTls && plainIp && profile.port == 443 {
            fixedPort = 8765
        } else {
            fixedPort = parsed.port ?? profile.port
        }
        var copy = profile
        copy.ipAddress = parsed.host
        copy.port = fixedPort
        copy.useTls = fixedTls
        return copy
    }
}

enum NetworkTools {
    static func getLocalIpv4Address() -> String? {
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let firstAddr = ifaddr else { return nil }
        defer { freeifaddrs(ifaddr) }

        var fallback: String?
        var ptr: UnsafeMutablePointer<ifaddrs>? = firstAddr
        while let current = ptr {
            defer { ptr = current.pointee.ifa_next }
            let flags = Int32(current.pointee.ifa_flags)
            guard (flags & IFF_UP) != 0, (flags & IFF_LOOPBACK) == 0 else { continue }
            guard let addr = current.pointee.ifa_addr, addr.pointee.sa_family == UInt8(AF_INET) else { continue }
            let name = String(cString: current.pointee.ifa_name)
            var ipBuf = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
            let ok = addr.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { sin in
                var saddr = sin.pointee.sin_addr
                return inet_ntop(AF_INET, &saddr, &ipBuf, socklen_t(INET_ADDRSTRLEN)) != nil
            }
            guard ok else { continue }
            let ip = String(cString: ipBuf)
            if name == "en0" && ip.hasPrefix("192.168.") { return ip }
            if name == "en0" { fallback = ip }
            else if fallback == nil && !ip.hasPrefix("169.254.") { fallback = ip }
        }
        return fallback
    }

    private static func subnetBroadcast() -> String? {
        guard let ip = getLocalIpv4Address() else { return nil }
        let parts = ip.split(separator: ".")
        guard parts.count == 4 else { return nil }
        return "\(parts[0]).\(parts[1]).\(parts[2]).255"
    }

    /// Real POSIX non-blocking TCP connect latency check. Returns ms or -1 if unreachable.
    static func pingHost(host: String, port: Int, timeoutMs: Int32 = 1000) async -> Int {
        await withCheckedContinuation { cont in
            DispatchQueue.global(qos: .userInitiated).async {
                let rtt = pingHostSync(host: host.trimmingCharacters(in: .whitespacesAndNewlines), port: port, timeoutMs: timeoutMs)
                cont.resume(returning: rtt)
            }
        }
    }

    private static func pingHostSync(host: String, port: Int, timeoutMs: Int32) -> Int {
        guard !host.isEmpty, (1...65535).contains(port) else { return -1 }
        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = UInt16(port).bigEndian

        let ptonRes = host.withCString { inet_pton(AF_INET, $0, &addr.sin_addr) }
        if ptonRes != 1 {
            var hints = addrinfo()
            hints.ai_family = AF_INET
            hints.ai_socktype = SOCK_STREAM
            var res: UnsafeMutablePointer<addrinfo>?
            guard getaddrinfo(host, String(port), &hints, &res) == 0, let info = res else { return -1 }
            defer { freeaddrinfo(res) }
            if let sa = info.pointee.ai_addr {
                addr = sa.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { $0.pointee }
            } else {
                return -1
            }
        }

        let fd = Darwin.socket(AF_INET, SOCK_STREAM, 0)
        guard fd >= 0 else { return -1 }
        defer { Darwin.close(fd) }

        let flags = fcntl(fd, F_GETFL, 0)
        _ = fcntl(fd, F_SETFL, flags | O_NONBLOCK)

        let start = CFAbsoluteTimeGetCurrent()
        let rc = withUnsafePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                Darwin.connect(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }

        if rc == 0 {
            return max(1, Int((CFAbsoluteTimeGetCurrent() - start) * 1000.0))
        }
        guard errno == EINPROGRESS else { return -1 }

        var pfd = pollfd(fd: fd, events: Int16(POLLOUT), revents: 0)
        let pr = Darwin.poll(&pfd, 1, timeoutMs)
        guard pr > 0 else { return -1 }

        var soErr: Int32 = 0
        var errLen = socklen_t(MemoryLayout<Int32>.size)
        guard getsockopt(fd, SOL_SOCKET, SO_ERROR, &soErr, &errLen) == 0, soErr == 0 else { return -1 }
        return max(1, Int((CFAbsoluteTimeGetCurrent() - start) * 1000.0))
    }

    static func sendWakeOnLan(macAddress: String) async throws {
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            DispatchQueue.global(qos: .userInitiated).async {
                do {
                    try sendWakeOnLanSync(macAddress: macAddress)
                    cont.resume()
                } catch {
                    cont.resume(throwing: error)
                }
            }
        }
    }

    private static func sendWakeOnLanSync(macAddress: String) throws {
        let cleaned = macAddress.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "-", with: ":")
        guard NetworkValidators.isValidMac(cleaned), !cleaned.isEmpty else {
            throw NSError(domain: "PulseDeck", code: 1, userInfo: [NSLocalizedDescriptionKey: "Неверный формат MAC-адреса. Используйте AA:BB:CC:DD:EE:FF"])
        }
        let bytes = cleaned.split(separator: ":").compactMap { UInt8($0, radix: 16) }
        guard bytes.count == 6 else {
            throw NSError(domain: "PulseDeck", code: 2, userInfo: [NSLocalizedDescriptionKey: "MAC-адрес должен содержать 6 байт"])
        }
        var packet = [UInt8](repeating: 0xFF, count: 6 + 16 * 6)
        for i in 0..<16 {
            for j in 0..<6 {
                packet[6 + i * 6 + j] = bytes[j]
            }
        }
        let fd = Darwin.socket(AF_INET, SOCK_DGRAM, 0)
        guard fd >= 0 else {
            throw NSError(domain: "PulseDeck", code: 3, userInfo: [NSLocalizedDescriptionKey: "Не удалось создать UDP-сокет"])
        }
        defer { Darwin.close(fd) }
        var yes: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_BROADCAST, &yes, socklen_t(MemoryLayout<Int32>.size))

        var targets = ["255.255.255.255"]
        if let sb = subnetBroadcast(), sb != "255.255.255.255" {
            targets.insert(sb, at: 0)
        }
        for ip in targets {
            var dest = sockaddr_in()
            dest.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
            dest.sin_family = sa_family_t(AF_INET)
            dest.sin_port = UInt16(9).bigEndian
            ip.withCString { _ = inet_pton(AF_INET, $0, &dest.sin_addr) }
            packet.withUnsafeBytes { rawBuf in
                withUnsafePointer(to: &dest) {
                    $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { saPtr in
                        _ = Darwin.sendto(fd, rawBuf.baseAddress, rawBuf.count, 0, saPtr, socklen_t(MemoryLayout<sockaddr_in>.size))
                    }
                }
            }
        }
    }

    static func findHostByIdentity(hostId: String, macAddress: String, timeoutMs: Int = 1100) async -> DiscoveredHost? {
        let cleanId = hostId.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanMac = macAddress.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().replacingOccurrences(of: "-", with: ":")
        guard !cleanId.isEmpty || !cleanMac.isEmpty else { return nil }
        return await withCheckedContinuation { cont in
            DispatchQueue.global(qos: .userInitiated).async {
                let hits = udpDiscoverSync(timeoutMs: timeoutMs)
                let match = hits.first { h in
                    (!cleanId.isEmpty && h.hostId.caseInsensitiveCompare(cleanId) == .orderedSame) ||
                    (!cleanMac.isEmpty && h.macAddress.lowercased().replacingOccurrences(of: "-", with: ":") == cleanMac)
                }
                cont.resume(returning: match)
            }
        }
    }

    static func scanLocalNetwork(
        onProgress: @escaping (Double) -> Void,
        onHostFound: @escaping (DiscoveredHost) -> Void
    ) async -> [DiscoveredHost] {
        guard let localIp = getLocalIpv4Address() else { return [] }
        var found: [DiscoveredHost] = []
        let lock = NSLock()

        let udpHits = await withCheckedContinuation { (cont: CheckedContinuation<[DiscoveredHost], Never>) in
            DispatchQueue.global(qos: .userInitiated).async {
                cont.resume(returning: udpDiscoverSync(timeoutMs: 900))
            }
        }
        for h in udpHits {
            found.append(h)
            onHostFound(h)
        }
        onProgress(0.2)

        let parts = localIp.split(separator: ".")
        guard parts.count == 4 else { return found }
        let prefix = "\(parts[0]).\(parts[1]).\(parts[2])"

        let doneCounter = NSLock()
        var doneCount = 0
        await withTaskGroup(of: Void.self) { group in
            for octet in 1...254 {
                if Task.isCancelled { break }
                let ip = "\(prefix).\(octet)"
                if ip == localIp { continue }
                if octet % 28 == 0 {
                    await group.waitForAll()
                }
                group.addTask {
                    let alreadyFound: Bool = {
                        lock.lock(); defer { lock.unlock() }
                        return found.contains { $0.ipAddress == ip && $0.port == 8765 }
                    }()
                    if !alreadyFound {
                        let rtt = await pingHost(host: ip, port: 8765, timeoutMs: 260)
                        if rtt > 0 {
                            let host = DiscoveredHost(ipAddress: ip, port: 8765, latencyMs: rtt)
                            let added: Bool = {
                                lock.lock(); defer { lock.unlock() }
                                if found.contains(where: { $0.ipAddress == ip && $0.port == 8765 }) { return false }
                                found.append(host)
                                return true
                            }()
                            if added { onHostFound(host) }
                        }
                    }
                    let progress: Double = {
                        doneCounter.lock(); defer { doneCounter.unlock() }
                        doneCount += 1
                        return 0.2 + 0.8 * (Double(doneCount) / 254.0)
                    }()
                    onProgress(progress)
                }
            }
        }
        return found.sorted { $0.latencyMs < $1.latencyMs }
    }

    private static func udpDiscoverSync(timeoutMs: Int) -> [DiscoveredHost] {
        let fd = Darwin.socket(AF_INET, SOCK_DGRAM, 0)
        guard fd >= 0 else { return [] }
        defer { Darwin.close(fd) }

        var yes: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_BROADCAST, &yes, socklen_t(MemoryLayout<Int32>.size))
        var tv = timeval(tv_sec: 0, tv_usec: 300_000)
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, socklen_t(MemoryLayout<timeval>.size))

        let payload = Array("PULSEDECK_DISCOVER".utf8)
        var bcasts = ["255.255.255.255"]
        if let sb = subnetBroadcast(), sb != "255.255.255.255" { bcasts.insert(sb, at: 0) }
        let sentAt = CFAbsoluteTimeGetCurrent()

        for ip in bcasts {
            var dest = sockaddr_in()
            dest.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
            dest.sin_family = sa_family_t(AF_INET)
            dest.sin_port = UInt16(8766).bigEndian
            ip.withCString { _ = inet_pton(AF_INET, $0, &dest.sin_addr) }
            payload.withUnsafeBytes { rawBuf in
                withUnsafePointer(to: &dest) {
                    $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { saPtr in
                        _ = Darwin.sendto(fd, rawBuf.baseAddress, rawBuf.count, 0, saPtr, socklen_t(MemoryLayout<sockaddr_in>.size))
                    }
                }
            }
        }

        var results: [DiscoveredHost] = []
        var buf = [UInt8](repeating: 0, count: 1500)
        let deadline = Date().addingTimeInterval(Double(timeoutMs) / 1000.0)
        while Date() < deadline {
            var from = sockaddr_in()
            var fromLen = socklen_t(MemoryLayout<sockaddr_in>.size)
            let n = withUnsafeMutablePointer(to: &from) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { saPtr in
                    Darwin.recvfrom(fd, &buf, buf.count, 0, saPtr, &fromLen)
                }
            }
            if n <= 0 { continue }
            var ipBuf = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
            var saddr = from.sin_addr
            guard inet_ntop(AF_INET, &saddr, &ipBuf, socklen_t(INET_ADDRSTRLEN)) != nil else { continue }
            let ip = String(cString: ipBuf)
            let data = Data(bytes: buf, count: n)
            guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  (json["app"] as? String) == "PulseDeck" else { continue }
            let port = (json["port"] as? Int) ?? 8765
            let rtt = max(1, Int((CFAbsoluteTimeGetCurrent() - sentAt) * 1000.0))
            let host = DiscoveredHost(
                ipAddress: ip,
                port: port,
                latencyMs: rtt,
                name: (json["name"] as? String) ?? "",
                hostId: (json["host_id"] as? String) ?? "",
                macAddress: (json["mac"] as? String) ?? "",
                tailscaleIp: (json["tailscale_ip"] as? String) ?? ""
            )
            if !results.contains(where: { $0.ipAddress == ip && $0.port == port }) {
                results.append(host)
            }
        }
        return results
    }
}
