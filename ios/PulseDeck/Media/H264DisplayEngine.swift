import Foundation
import UIKit
import SwiftUI
import AVFoundation
import CoreMedia
import VideoToolbox

final class H264DisplayUIView: UIView {
    override class var layerClass: AnyClass { AVSampleBufferDisplayLayer.self }
    var displayLayer: AVSampleBufferDisplayLayer { layer as! AVSampleBufferDisplayLayer }
}

/// Hardware-accelerated zero-latency H.264 display engine using Apple VideoToolbox / AVSampleBufferDisplayLayer.
/// Parses Annex-B NAL units (SPS/PPS/IDR/P-frames) into AVCC CMSampleBuffers with DisplayImmediately flag.
final class H264DisplayEngine {
    private weak var displayLayer: AVSampleBufferDisplayLayer?
    private let queue = DispatchQueue(label: "com.pulsedeck.h264.display", qos: .userInteractive)

    private var formatDesc: CMVideoFormatDescription?
    private var sps: Data?
    private var pps: Data?
    private var awaitingKeyframe = true
    private var failureCount = 0
    private var videoWidth = 1280
    private var videoHeight = 720

    var onFrameRendered: ((_ decodeMs: Int, _ encMs: Int, _ width: Int, _ height: Int) -> Void)?
    var onRequestIdr: (() -> Void)?
    var onFailed: ((String) -> Void)?

    func attach(layer: AVSampleBufferDisplayLayer?) {
        queue.async { [weak self] in
            guard let self else { return }
            self.displayLayer = layer
            self.awaitingKeyframe = true
            self.formatDesc = nil
            DispatchQueue.main.async {
                layer?.flushAndRemoveImage()
            }
            self.onRequestIdr?()
        }
    }

    func markAwaitingKeyframe() {
        queue.async { [weak self] in
            self?.awaitingKeyframe = true
        }
    }

    func reset() {
        queue.async { [weak self] in
            guard let self else { return }
            self.sps = nil
            self.pps = nil
            self.formatDesc = nil
            self.awaitingKeyframe = true
            self.failureCount = 0
            let layer = self.displayLayer
            DispatchQueue.main.async {
                layer?.flushAndRemoveImage()
            }
        }
    }

    func submitAnnexB(_ data: Data, isKeyframe: Bool, encMs: Int) {
        guard !data.isEmpty else { return }
        queue.async { [weak self] in
            self?.processFrame(data, isKeyframeHint: isKeyframe, encMs: encMs)
        }
    }

    private func processFrame(_ annexB: Data, isKeyframeHint: Bool, encMs: Int) {
        guard let layer = displayLayer else { return }
        let t0 = CFAbsoluteTimeGetCurrent()
        let nals = splitAnnexBNals(annexB)
        guard !nals.isEmpty else { return }

        var hasIdr = isKeyframeHint
        var sliceNals: [Data] = []
        var paramUpdated = false

        for nal in nals {
            guard !nal.isEmpty else { continue }
            let nalType = nal[nal.startIndex] & 0x1F
            switch nalType {
            case 7: // SPS
                if sps != nal {
                    sps = nal
                    paramUpdated = true
                }
            case 8: // PPS
                if pps != nal {
                    pps = nal
                    paramUpdated = true
                }
            case 5: // IDR
                hasIdr = true
                sliceNals.append(nal)
            case 1: // Non-IDR slice
                sliceNals.append(nal)
            default:
                break
            }
        }

        if paramUpdated, let spsData = sps, let ppsData = pps {
            if let desc = createFormatDescription(sps: spsData, pps: ppsData) {
                formatDesc = desc
                let dims = CMVideoFormatDescriptionGetDimensions(desc)
                if dims.width > 0 && dims.height > 0 {
                    videoWidth = Int(dims.width)
                    videoHeight = Int(dims.height)
                }
            }
        }

        if awaitingKeyframe {
            guard hasIdr && formatDesc != nil else { return }
            awaitingKeyframe = false
        }

        guard let desc = formatDesc, !sliceNals.isEmpty else {
            if awaitingKeyframe == false {
                awaitingKeyframe = true
                onRequestIdr?()
            }
            return
        }

        // Convert NAL units to length-prefixed AVCC buffer
        var totalSize = 0
        for n in sliceNals { totalSize += 4 + n.count }
        var avcc = Data(capacity: totalSize)
        for n in sliceNals {
            var lenBE = UInt32(n.count).bigEndian
            withUnsafeBytes(of: &lenBE) { avcc.append(contentsOf: $0) }
            avcc.append(n)
        }

        guard let sampleBuf = makeSampleBuffer(avcc: avcc, formatDesc: desc) else {
            recordFailure("SampleBuffer error")
            return
        }

        failureCount = 0
        DispatchQueue.main.async {
            if layer.status == .failed {
                layer.flush()
            }
            if layer.isReadyForMoreMediaData {
                layer.enqueue(sampleBuf)
            } else {
                layer.flush()
                layer.enqueue(sampleBuf)
            }
        }

        let decMs = max(1, Int((CFAbsoluteTimeGetCurrent() - t0) * 1000.0))
        onFrameRendered?(decMs, encMs, videoWidth, videoHeight)
    }

    private func recordFailure(_ reason: String) {
        failureCount += 1
        awaitingKeyframe = true
        if failureCount >= 4 {
            failureCount = 0
            onFailed?(reason)
        } else {
            onRequestIdr?()
        }
    }

    private func createFormatDescription(sps: Data, pps: Data) -> CMVideoFormatDescription? {
        var formatDesc: CMVideoFormatDescription?
        let status: OSStatus = sps.withUnsafeBytes { spsRaw in
            pps.withUnsafeBytes { ppsRaw in
                guard let spsBase = spsRaw.bindMemory(to: UInt8.self).baseAddress,
                      let ppsBase = ppsRaw.bindMemory(to: UInt8.self).baseAddress else {
                    return -1
                }
                let paramPointers: [UnsafePointer<UInt8>] = [spsBase, ppsBase]
                let paramSizes: [Int] = [sps.count, pps.count]
                return paramPointers.withUnsafeBufferPointer { ptrBuf in
                    paramSizes.withUnsafeBufferPointer { sizeBuf in
                        CMVideoFormatDescriptionCreateFromH264ParameterSets(
                            allocator: kCFAllocatorDefault,
                            parameterSetCount: 2,
                            parameterSetPointers: ptrBuf.baseAddress!,
                            parameterSetSizes: sizeBuf.baseAddress!,
                            nalUnitHeaderLength: 4,
                            formatDescriptionOut: &formatDesc
                        )
                    }
                }
            }
        }
        return status == noErr ? formatDesc : nil
    }

    private func makeSampleBuffer(avcc: Data, formatDesc: CMVideoFormatDescription) -> CMSampleBuffer? {
        var blockBuffer: CMBlockBuffer?
        let allocStatus = CMBlockBufferCreateWithMemoryBlock(
            allocator: kCFAllocatorDefault,
            memoryBlock: nil,
            blockLength: avcc.count,
            blockAllocator: kCFAllocatorDefault,
            customBlockSource: nil,
            offsetToData: 0,
            dataLength: avcc.count,
            flags: 0,
            blockBufferOut: &blockBuffer
        )
        guard allocStatus == kCMBlockBufferNoErr, let bb = blockBuffer else { return nil }

        let copyStatus: OSStatus = avcc.withUnsafeBytes { raw in
            guard let base = raw.baseAddress else { return -1 }
            return CMBlockBufferReplaceDataBytes(
                with: base,
                blockBuffer: bb,
                offsetIntoDestination: 0,
                dataLength: avcc.count
            )
        }
        guard copyStatus == kCMBlockBufferNoErr else { return nil }

        var sampleBuffer: CMSampleBuffer?
        var timing = CMSampleTimingInfo(
            duration: .invalid,
            presentationTimeStamp: CMClockGetTime(CMClockGetHostTimeClock()),
            decodeTimeStamp: .invalid
        )
        let sizes: [Int] = [avcc.count]
        let sbStatus = sizes.withUnsafeBufferPointer { sizesBuf in
            CMSampleBufferCreateReady(
                allocator: kCFAllocatorDefault,
                dataBuffer: bb,
                formatDescription: formatDesc,
                sampleCount: 1,
                sampleTimingEntryCount: 1,
                sampleTimingArray: &timing,
                sampleSizeEntryCount: 1,
                sampleSizeArray: sizesBuf.baseAddress,
                sampleBufferOut: &sampleBuffer
            )
        }
        guard sbStatus == noErr, let sb = sampleBuffer else { return nil }

        if let attachments = CMSampleBufferGetSampleAttachmentsArray(sb, createIfNecessary: true),
           CFArrayGetCount(attachments) > 0,
           let rawDict = CFArrayGetValueAtIndex(attachments, 0) {
            let dict = unsafeBitCast(rawDict, to: CFMutableDictionary.self)
            CFDictionarySetValue(
                dict,
                Unmanaged.passUnretained(kCMSampleAttachmentKey_DisplayImmediately).toOpaque(),
                Unmanaged.passUnretained(kCFBooleanTrue).toOpaque()
            )
        }
        return sb
    }

    private func splitAnnexBNals(_ data: Data) -> [Data] {
        let bytes = [UInt8](data)
        let count = bytes.count
        var starts: [(index: Int, prefixLen: Int)] = []
        var i = 0
        while i < count - 3 {
            if bytes[i] == 0 && bytes[i + 1] == 0 {
                if bytes[i + 2] == 1 {
                    starts.append((i, 3))
                    i += 3
                    continue
                }
                if i < count - 4 && bytes[i + 2] == 0 && bytes[i + 3] == 1 {
                    starts.append((i, 4))
                    i += 4
                    continue
                }
            }
            i += 1
        }
        guard !starts.isEmpty else { return [] }
        var out: [Data] = []
        out.reserveCapacity(starts.count)
        for idx in 0..<starts.count {
            let s = starts[idx]
            let contentStart = s.index + s.prefixLen
            let contentEnd = (idx + 1 < starts.count) ? starts[idx + 1].index : count
            if contentStart < contentEnd {
                out.append(Data(bytes[contentStart..<contentEnd]))
            }
        }
        return out
    }
}

struct H264DisplayView: UIViewRepresentable {
    let engine: H264DisplayEngine
    let scaleMode: ScaleMode

    func makeUIView(context: Context) -> H264DisplayUIView {
        let view = H264DisplayUIView()
        view.backgroundColor = .black
        view.displayLayer.videoGravity = gravity(for: scaleMode)
        engine.attach(layer: view.displayLayer)
        return view
    }

    func updateUIView(_ uiView: H264DisplayUIView, context: Context) {
        uiView.displayLayer.videoGravity = gravity(for: scaleMode)
    }

    static func dismantleUIView(_ uiView: H264DisplayUIView, coordinator: ()) {
        uiView.displayLayer.flushAndRemoveImage()
    }

    private func gravity(for mode: ScaleMode) -> AVLayerVideoGravity {
        switch mode {
        case .fit: return .resizeAspect
        case .fill: return .resizeAspectFill
        case .original: return .resizeAspect
        }
    }
}
