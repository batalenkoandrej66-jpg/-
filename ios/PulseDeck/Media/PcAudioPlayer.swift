import Foundation
import AVFoundation

/// Low-latency PCM audio player for PulseDeckHost WASAPI Loopback packets:
/// Format: [0x02, channels(uint8), rateLo, rateHi, ...int16 LE PCM...]
final class PcAudioPlayer {
    private let queue = DispatchQueue(label: "com.pulsedeck.audio", qos: .userInteractive)
    private var engine: AVAudioEngine?
    private var playerNode: AVAudioPlayerNode?
    private var renderFormat: AVAudioFormat?
    private var currentRate = 0
    private var currentChannels = 0
    private var volume: Float = 1.0
    private var muted: Bool = false

    func playPacket(_ packet: Data) {
        guard packet.count > 4 else { return }
        let base = packet.startIndex
        guard packet[base] == 0x02 else { return }
        let channels = max(1, min(2, Int(packet[base + 1])))
        let rate = max(8000, min(48000, Int(packet[base + 2]) | (Int(packet[base + 3]) << 8)))
        let pcmData = packet.subdata(in: (base + 4)..<packet.endIndex)

        queue.async { [weak self] in
            self?.enqueuePcm(pcmData, sampleRate: rate, channels: channels)
        }
    }

    func setVolume(_ vol: Float) {
        let v = min(1, max(0, vol))
        queue.async { [weak self] in
            guard let self else { return }
            self.volume = v
            self.playerNode?.volume = self.muted ? 0 : v
        }
    }

    func setMuted(_ isMuted: Bool) {
        queue.async { [weak self] in
            guard let self else { return }
            self.muted = isMuted
            self.playerNode?.volume = isMuted ? 0 : self.volume
        }
    }

    func release() {
        queue.async { [weak self] in
            self?.releaseInternal()
        }
    }

    private func enqueuePcm(_ pcmData: Data, sampleRate: Int, channels: Int) {
        if engine == nil || currentRate != sampleRate || currentChannels != channels {
            recreateEngine(sampleRate: sampleRate, channels: channels)
        }
        guard let node = playerNode, let fmt = renderFormat else { return }
        let bytesPerFrame = channels * 2
        let frameCount = pcmData.count / bytesPerFrame
        guard frameCount > 0,
              let buffer = AVAudioPCMBuffer(pcmFormat: fmt, frameCapacity: AVAudioFrameCount(frameCount)),
              let channelData = buffer.floatChannelData else { return }
        buffer.frameLength = AVAudioFrameCount(frameCount)

        pcmData.withUnsafeBytes { raw in
            guard let base = raw.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return }
            for f in 0..<frameCount {
                for c in 0..<channels {
                    let off = (f * channels + c) * 2
                    let lo = UInt16(base[off])
                    let hi = UInt16(base[off + 1]) << 8
                    let sample = Int16(bitPattern: lo | hi)
                    channelData[c][f] = Float(sample) / 32768.0
                }
            }
        }
        node.scheduleBuffer(buffer, completionHandler: nil)
        if !node.isPlaying {
            node.play()
        }
    }

    private func recreateEngine(sampleRate: Int, channels: Int) {
        releaseInternal()
        currentRate = sampleRate
        currentChannels = channels
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, mode: .default, options: [.mixWithOthers])
            try session.setActive(true)
        } catch {
            // Continue gracefully
        }

        let eng = AVAudioEngine()
        let node = AVAudioPlayerNode()
        guard let fmt = AVAudioFormat(
            commonFormat: .pcmFormatFloat32,
            sampleRate: Double(sampleRate),
            channels: AVAudioChannelCount(channels),
            interleaved: false
        ) else { return }

        eng.attach(node)
        eng.connect(node, to: eng.mainMixerNode, format: fmt)
        node.volume = muted ? 0 : volume
        do {
            try eng.start()
            node.play()
            engine = eng
            playerNode = node
            renderFormat = fmt
        } catch {
            releaseInternal()
        }
    }

    private func releaseInternal() {
        playerNode?.stop()
        engine?.stop()
        playerNode = nil
        engine = nil
        renderFormat = nil
        currentRate = 0
        currentChannels = 0
    }
}
