import Foundation
import Darwin

/// Direct low-latency UDP video/input channel compatible with PulseDeckHost PDV1/PDI1 protocol.
/// Uses a pre-allocated 512KB contiguous reassembly buffer to keep GC/memory churn minimal.
final class UdpVideoChannel {
    private let host: String
    private let port: Int
    private let token: UInt32
    private let onFrame: (_ data: Data, _ isH264: Bool, _ isKeyframe: Bool, _ encMs: Int) -> Void
    private let onUdpActive: () -> Void
    private let onUdpTimeout: () -> Void
    private let onFrameDropped: (_ isH264: Bool) -> Void

    private let recvQueue = DispatchQueue(label: "com.pulsedeck.udp.recv", qos: .userInteractive)
    private let inputQueue = DispatchQueue(label: "com.pulsedeck.udp.input", qos: .userInteractive)
    private let stateLock = NSLock()

    private var fd: Int32 = -1
    private var targetAddr = sockaddr_in()
    private var hasTargetAddr = false
    private var running = false
    private var acked = false
    private var windowExpected = 0
    private var windowDropped = 0
    private var bytesWindow: Int64 = 0

    private let headerSize = 22
    private let fixedStride = 1180
    private let flagKeyframe: UInt8 = 0x01
    private let flagH264: UInt8 = 0x02

    var isAcked: Bool {
        stateLock.lock(); defer { stateLock.unlock() }
        return running && acked
    }

    init(
        host: String,
        port: Int,
        token: UInt32,
        onFrame: @escaping (Data, Bool, Bool, Int) -> Void,
        onUdpActive: @escaping () -> Void,
        onUdpTimeout: @escaping () -> Void,
        onFrameDropped: @escaping (Bool) -> Void
    ) {
        self.host = host
        self.port = port
        self.token = token
        self.onFrame = onFrame
        self.onUdpActive = onUdpActive
        self.onUdpTimeout = onUdpTimeout
        self.onFrameDropped = onFrameDropped
    }

    func consumeStats() -> (lossPct: Float, bytes: Int64) {
        stateLock.lock(); defer { stateLock.unlock() }
        let exp = windowExpected
        let drp = windowDropped
        let bytes = bytesWindow
        windowExpected = 0
        windowDropped = 0
        bytesWindow = 0
        let loss: Float = exp > 0 ? min(100, max(0, Float(drp) * 100.0 / Float(exp))) : 0
        return (loss, bytes)
    }

    func sendInputPacket(_ jsonData: Data) -> Bool {
        stateLock.lock()
        let sockFd = fd
        let isOk = running && acked && hasTargetAddr && sockFd >= 0
        var addr = targetAddr
        stateLock.unlock()
        guard isOk, jsonData.count <= 1400 else { return false }

        var packet = Data(capacity: 8 + jsonData.count)
        packet.append(contentsOf: Array("PDI1".utf8))
        var tokLE = token.littleEndian
        withUnsafeBytes(of: &tokLE) { packet.append(contentsOf: $0) }
        packet.append(jsonData)

        inputQueue.async {
            packet.withUnsafeBytes { rawBuf in
                withUnsafePointer(to: &addr) {
                    $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { saPtr in
                        _ = Darwin.sendto(sockFd, rawBuf.baseAddress, rawBuf.count, 0, saPtr, socklen_t(MemoryLayout<sockaddr_in>.size))
                    }
                }
            }
        }
        return true
    }

    func start() {
        stateLock.lock()
        if running { stateLock.unlock(); return }
        running = true
        acked = false
        stateLock.unlock()

        recvQueue.async { [weak self] in
            self?.runLoop()
        }
    }

    func stop() {
        stateLock.lock()
        running = false
        acked = false
        let sockFd = fd
        fd = -1
        stateLock.unlock()
        if sockFd >= 0 {
            Darwin.close(sockFd)
        }
    }

    private func resolveTarget() -> sockaddr_in? {
        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = UInt16(port).bigEndian
        let ok = host.withCString { inet_pton(AF_INET, $0, &addr.sin_addr) }
        if ok == 1 { return addr }

        var hints = addrinfo()
        hints.ai_family = AF_INET
        hints.ai_socktype = SOCK_DGRAM
        var res: UnsafeMutablePointer<addrinfo>?
        guard getaddrinfo(host, String(port), &hints, &res) == 0, let info = res else { return nil }
        defer { freeaddrinfo(res) }
        return info.pointee.ai_addr?.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { $0.pointee }
    }

    private func sendHello(sockFd: Int32, addr: inout sockaddr_in) {
        var hello = Data(capacity: 14)
        hello.append(contentsOf: Array("PDV1_HELLO".utf8))
        var tokLE = token.littleEndian
        withUnsafeBytes(of: &tokLE) { hello.append(contentsOf: $0) }
        hello.withUnsafeBytes { rawBuf in
            withUnsafePointer(to: &addr) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { saPtr in
                    _ = Darwin.sendto(sockFd, rawBuf.baseAddress, rawBuf.count, 0, saPtr, socklen_t(MemoryLayout<sockaddr_in>.size))
                }
            }
        }
    }

    private func isStillRunning() -> Bool {
        stateLock.lock(); defer { stateLock.unlock() }
        return running
    }

    private func readUInt32LE(_ buf: [UInt8], offset: Int) -> UInt32 {
        UInt32(buf[offset])
            | (UInt32(buf[offset + 1]) << 8)
            | (UInt32(buf[offset + 2]) << 16)
            | (UInt32(buf[offset + 3]) << 24)
    }

    private func readUInt16LE(_ buf: [UInt8], offset: Int) -> Int {
        Int(buf[offset]) | (Int(buf[offset + 1]) << 8)
    }

    private func runLoop() {
        guard var addr = resolveTarget() else {
            onUdpTimeout()
            return
        }
        let sockFd = Darwin.socket(AF_INET, SOCK_DGRAM, 0)
        guard sockFd >= 0 else {
            onUdpTimeout()
            return
        }
        var rcvBuf: Int32 = 512 * 1024
        setsockopt(sockFd, SOL_SOCKET, SO_RCVBUF, &rcvBuf, socklen_t(MemoryLayout<Int32>.size))
        var sndBuf: Int32 = 128 * 1024
        setsockopt(sockFd, SOL_SOCKET, SO_SNDBUF, &sndBuf, socklen_t(MemoryLayout<Int32>.size))
        var tv = timeval(tv_sec: 0, tv_usec: 350_000)
        setsockopt(sockFd, SOL_SOCKET, SO_RCVTIMEO, &tv, socklen_t(MemoryLayout<timeval>.size))

        stateLock.lock()
        fd = sockFd
        targetAddr = addr
        hasTargetAddr = true
        stateLock.unlock()

        // Periodic keepalive / initial handshake
        DispatchQueue.global(qos: .utility).async { [weak self] in
            guard let self else { return }
            var elapsedMs = 0
            while self.isStillRunning() {
                var a = addr
                self.sendHello(sockFd: sockFd, addr: &a)
                let isNowAcked = self.isAcked
                let sleepMs = isNowAcked ? 2500 : 400
                Thread.sleep(forTimeInterval: Double(sleepMs) / 1000.0)
                elapsedMs += sleepMs
                if !self.isAcked && elapsedMs >= 2400 && self.isStillRunning() {
                    self.onUdpTimeout()
                    break
                }
            }
        }

        var recvBuf = [UInt8](repeating: 0, count: 1600)
        var assemblyBuf = [UInt8](repeating: 0, count: 512 * 1024)
        var chunkSeen = [Bool](repeating: false, count: 512)
        var fallbackChunks: [[UInt8]?] = []

        var currentFrameId: Int64 = -1
        var currentIsH264 = true
        var expectedChunks = 0
        var receivedChunks = 0
        var assembledMaxEnd = 0
        var useFastBuf = true

        while isStillRunning() {
            let n = Darwin.recv(sockFd, &recvBuf, recvBuf.count, 0)
            if n < 12 { continue }

            // Check PDV1_ACK (8 + 4 bytes)
            if recvBuf[0] == 0x50 && recvBuf[1] == 0x44 && recvBuf[2] == 0x56 && recvBuf[3] == 0x31 && recvBuf[4] == 0x5F && recvBuf[5] == 0x41 {
                let ackTok = readUInt32LE(recvBuf, offset: 8)
                if ackTok == token {
                    var becameActive = false
                    stateLock.lock()
                    if !acked { acked = true; becameActive = true }
                    stateLock.unlock()
                    if becameActive { onUdpActive() }
                }
                continue
            }

            if n < headerSize { continue }
            guard recvBuf[0] == 0x50 && recvBuf[1] == 0x44 && recvBuf[2] == 0x56 && recvBuf[3] == 0x31 else { continue }
            let pktTok = readUInt32LE(recvBuf, offset: 4)
            guard pktTok == token else { continue }

            var becameActive = false
            stateLock.lock()
            if !acked { acked = true; becameActive = true }
            bytesWindow += Int64(n)
            stateLock.unlock()
            if becameActive { onUdpActive() }

            let frameId = Int64(readUInt32LE(recvBuf, offset: 8))
            let chunkIdx = readUInt16LE(recvBuf, offset: 12)
            let chunkCount = readUInt16LE(recvBuf, offset: 14)
            let flags = recvBuf[20]
            let encMs = Int(recvBuf[21])
            guard chunkCount > 0, chunkIdx < chunkCount else { continue }

            let isKey = (flags & flagKeyframe) != 0
            let isH264 = (flags & flagH264) != 0

            if currentFrameId != -1 && frameId < currentFrameId {
                continue
            }

            if frameId != currentFrameId {
                if currentFrameId != -1 && receivedChunks < expectedChunks {
                    stateLock.lock(); windowDropped += 1; stateLock.unlock()
                    onFrameDropped(currentIsH264)
                }
                if currentFrameId != -1 && frameId > currentFrameId + 1 {
                    let gap = Int(min(50, frameId - currentFrameId - 1))
                    stateLock.lock()
                    windowExpected += gap
                    windowDropped += gap
                    stateLock.unlock()
                    onFrameDropped(isH264)
                }
                stateLock.lock(); windowExpected += 1; stateLock.unlock()
                currentFrameId = frameId
                currentIsH264 = isH264
                expectedChunks = chunkCount
                receivedChunks = 0
                assembledMaxEnd = 0
                if chunkCount * fixedStride <= assemblyBuf.count {
                    useFastBuf = true
                    if chunkSeen.count < chunkCount {
                        chunkSeen = [Bool](repeating: false, count: chunkCount)
                    } else {
                        for i in 0..<chunkCount { chunkSeen[i] = false }
                    }
                    fallbackChunks = []
                } else {
                    useFastBuf = false
                    fallbackChunks = Array(repeating: nil, count: chunkCount)
                }
            }

            let payloadLen = n - headerSize
            if useFastBuf {
                let destOffset = chunkIdx * fixedStride
                let strideOk = (chunkIdx == chunkCount - 1 && payloadLen <= fixedStride) ||
                               (chunkIdx < chunkCount - 1 && payloadLen == fixedStride)
                if strideOk && destOffset + payloadLen <= assemblyBuf.count {
                    if !chunkSeen[chunkIdx] {
                        assemblyBuf.replaceSubrange(destOffset..<(destOffset + payloadLen), with: recvBuf[headerSize..<n])
                        chunkSeen[chunkIdx] = true
                        if destOffset + payloadLen > assembledMaxEnd {
                            assembledMaxEnd = destOffset + payloadLen
                        }
                        receivedChunks += 1
                    }
                } else {
                    useFastBuf = false
                    fallbackChunks = Array(repeating: nil, count: expectedChunks)
                    for i in 0..<expectedChunks where chunkSeen[i] {
                        let off = i * fixedStride
                        let len = (i == expectedChunks - 1) ? max(0, assembledMaxEnd - off) : fixedStride
                        fallbackChunks[i] = Array(assemblyBuf[off..<(off + len)])
                    }
                    if fallbackChunks[chunkIdx] == nil {
                        fallbackChunks[chunkIdx] = Array(recvBuf[headerSize..<n])
                        receivedChunks += 1
                    }
                }
            } else if fallbackChunks[chunkIdx] == nil {
                fallbackChunks[chunkIdx] = Array(recvBuf[headerSize..<n])
                receivedChunks += 1
            }

            if receivedChunks == expectedChunks {
                let fullData: Data
                if useFastBuf {
                    fullData = Data(bytes: assemblyBuf, count: assembledMaxEnd)
                } else {
                    var total = 0
                    for p in fallbackChunks { total += p?.count ?? 0 }
                    var out = Data(capacity: total)
                    for p in fallbackChunks {
                        if let part = p { out.append(contentsOf: part) }
                    }
                    fullData = out
                }
                currentFrameId = -1
                expectedChunks = 0
                receivedChunks = 0
                assembledMaxEnd = 0
                fallbackChunks = []
                onFrame(fullData, isH264, isKey, encMs)
            }
        }
    }
}
