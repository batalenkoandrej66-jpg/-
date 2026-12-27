import SwiftUI
import UIKit

// MARK: - StarDesk-style Touchpad Overlay
struct StarDeskTouchpadOverlay: View {
    @ObservedObject var vm: SessionViewModel
    let showButtons: Bool

    @State private var virtualCursor: CGPoint = CGPoint(x: 0.5, y: 0.5)
    @State private var lastDragLocation: CGPoint?
    @State private var lastTapTime: Date = .distantPast
    @State private var isDraggingLmb = false
    @State private var lastZoomScale: CGFloat = 1.0
    @State private var scrollAccumulator: CGFloat = 0

    var body: some View {
        GeometryReader { geo in
            ZStack {
                TouchpadGestureView(
                    onTouchDown: { pt in
                        let norm = normalized(pt, in: geo.size)
                        lastDragLocation = pt
                        if vm.mouseMode == .absolute {
                            vm.sendMouseAbs(normX: Float(norm.x), normY: Float(norm.y))
                        }
                        let now = Date()
                        if now.timeIntervalSince(lastTapTime) < 0.28 {
                            isDraggingLmb = true
                            vm.sendMouseButton(.left, pressed: true)
                            haptic(.light)
                        }
                        lastTapTime = now
                    },
                    onTouchMove: { pt in
                        guard let prev = lastDragLocation else {
                            lastDragLocation = pt
                            return
                        }
                        let dx = pt.x - prev.x
                        let dy = pt.y - prev.y
                        lastDragLocation = pt

                        if vm.mouseMode == .absolute {
                            let norm = normalized(pt, in: geo.size)
                            vm.sendMouseAbs(normX: Float(norm.x), normY: Float(norm.y))
                        } else {
                            let sens = Float(vm.mouseSensitivity)
                            let nx = min(1, max(0, virtualCursor.x + (dx * CGFloat(sens)) / max(1, geo.size.width)))
                            let ny = min(1, max(0, virtualCursor.y + (dy * CGFloat(sens)) / max(1, geo.size.height)))
                            virtualCursor = CGPoint(x: nx, y: ny)
                            vm.sendMouseRel(dx: Float(dx) * sens, dy: Float(dy) * sens)
                        }
                    },
                    onTouchUp: { wasTap in
                        lastDragLocation = nil
                        if isDraggingLmb {
                            isDraggingLmb = false
                            vm.sendMouseButton(.left, pressed: false)
                        } else if wasTap {
                            vm.sendMouseClick(.left)
                        }
                    },
                    onLongPress: { pt in
                        if vm.mouseMode == .absolute {
                            let norm = normalized(pt, in: geo.size)
                            vm.sendMouseAbs(normX: Float(norm.x), normY: Float(norm.y))
                        }
                        haptic(.medium)
                        vm.sendMouseClick(.right)
                    },
                    onTwoFingerTap: {
                        haptic(.light)
                        vm.sendMouseClick(.right)
                    },
                    onTwoFingerScroll: { dy in
                        scrollAccumulator += dy
                        if abs(scrollAccumulator) >= 8 {
                            vm.sendMouseScroll(dy: Float(-scrollAccumulator / 8.0))
                            scrollAccumulator = 0
                        }
                    },
                    onPinch: { scale, finished in
                        if finished {
                            lastZoomScale = vm.zoomScale
                        } else {
                            vm.setZoomPan(scale: lastZoomScale * scale, offset: vm.panOffset)
                        }
                    }
                )
                .ignoresSafeArea()

                // Virtual white cursor in relative / FPS mouse mode
                if vm.mouseMode == .relative {
                    VirtualCursorShape()
                        .fill(Color.white)
                        .overlay(VirtualCursorShape().stroke(Color.black, lineWidth: 1.5))
                        .frame(width: 18, height: 22)
                        .position(
                            x: virtualCursor.x * geo.size.width,
                            y: virtualCursor.y * geo.size.height
                        )
                        .allowsHitTesting(false)
                        .shadow(color: .black.opacity(0.6), radius: 3)
                }

                // Floating LMB / MMB / RMB bar at bottom
                if showButtons {
                    VStack {
                        Spacer()
                        HStack(spacing: 10) {
                            MouseHoldButton(label: "ЛКМ", width: 88, accent: PDTheme.neonCyan) { pressed in
                                vm.sendMouseButton(.left, pressed: pressed)
                            }
                            MouseHoldButton(label: "СКМ", width: 58, accent: PDTheme.steelMuted) { pressed in
                                vm.sendMouseButton(.middle, pressed: pressed)
                            }
                            MouseHoldButton(label: "ПКМ", width: 88, accent: PDTheme.neonPurple) { pressed in
                                vm.sendMouseButton(.right, pressed: pressed)
                            }
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(PDTheme.obsidianBgElevated.opacity(vm.overlayOpacity * 0.85))
                        .clipShape(Capsule())
                        .overlay(Capsule().stroke(PDTheme.graphiteOutlineGlow, lineWidth: 1))
                        .padding(.bottom, 16)
                    }
                }
            }
        }
    }

    private func normalized(_ pt: CGPoint, in size: CGSize) -> CGPoint {
        let w = max(1, size.width)
        let h = max(1, size.height)
        return CGPoint(
            x: min(1, max(0, pt.x / w)),
            y: min(1, max(0, pt.y / h))
        )
    }

    private func haptic(_ style: UIImpactFeedbackGenerator.FeedbackStyle) {
        UIImpactFeedbackGenerator(style: style).impactOccurred()
    }
}

private struct VirtualCursorShape: Shape {
    func path(in rect: CGRect) -> Path {
        var p = Path()
        p.move(to: CGPoint(x: 0, y: 0))
        p.addLine(to: CGPoint(x: rect.width * 0.9, y: rect.height * 0.62))
        p.addLine(to: CGPoint(x: rect.width * 0.52, y: rect.height * 0.66))
        p.addLine(to: CGPoint(x: rect.width * 0.36, y: rect.height))
        p.closeSubpath()
        return p
    }
}

private struct MouseHoldButton: View {
    let label: String
    let width: CGFloat
    let accent: Color
    let onPressChanged: (Bool) -> Void

    @State private var isPressed = false

    var body: some View {
        Text(label)
            .font(.system(size: 13, weight: .bold))
            .foregroundColor(isPressed ? PDTheme.obsidianBg : accent)
            .frame(width: width, height: 42)
            .background(isPressed ? accent : PDTheme.graphiteSurfaceVariant.opacity(0.9))
            .overlay(Capsule().stroke(accent.opacity(0.65), lineWidth: 1))
            .clipShape(Capsule())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { _ in
                        if !isPressed {
                            isPressed = true
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            onPressChanged(true)
                        }
                    }
                    .onEnded { _ in
                        isPressed = false
                        onPressChanged(false)
                    }
            )
    }
}

/// UIKit multi-touch gesture recognizer bridge for ultra-low-latency touchpad handling.
private struct TouchpadGestureView: UIViewRepresentable {
    let onTouchDown: (CGPoint) -> Void
    let onTouchMove: (CGPoint) -> Void
    let onTouchUp: (_ wasTap: Bool) -> Void
    let onLongPress: (CGPoint) -> Void
    let onTwoFingerTap: () -> Void
    let onTwoFingerScroll: (CGFloat) -> Void
    let onPinch: (CGFloat, Bool) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(parent: self) }

    func makeUIView(context: Context) -> TouchpadUIView {
        let view = TouchpadUIView()
        view.backgroundColor = .clear
        view.isMultipleTouchEnabled = true
        view.coordinator = context.coordinator

        let lp = UILongPressGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleLongPress(_:)))
        lp.minimumPressDuration = 0.42
        lp.allowableMovement = 14
        view.addGestureRecognizer(lp)

        let twoTap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleTwoFingerTap(_:)))
        twoTap.numberOfTouchesRequired = 2
        view.addGestureRecognizer(twoTap)

        let twoPan = UIPanGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleTwoFingerPan(_:)))
        twoPan.minimumNumberOfTouches = 2
        twoPan.maximumNumberOfTouches = 2
        view.addGestureRecognizer(twoPan)

        let pinch = UIPinchGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handlePinch(_:)))
        view.addGestureRecognizer(pinch)

        return view
    }

    func updateUIView(_ uiView: TouchpadUIView, context: Context) {
        context.coordinator.parent = self
    }

    final class TouchpadUIView: UIView {
        weak var coordinator: Coordinator?
        private var startPoint: CGPoint?
        private var movedDist: CGFloat = 0
        private var activeMultiTouch = false

        override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
            let count = event?.allTouches?.filter { $0.phase != .ended && $0.phase != .cancelled }.count ?? touches.count
            if count > 1 {
                activeMultiTouch = true
                return
            }
            guard let t = touches.first else { return }
            let pt = t.location(in: self)
            startPoint = pt
            movedDist = 0
            activeMultiTouch = false
            coordinator?.parent.onTouchDown(pt)
        }

        override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
            if activeMultiTouch { return }
            guard let t = touches.first else { return }
            let pt = t.location(in: self)
            if let s = startPoint {
                movedDist = max(movedDist, hypot(pt.x - s.x, pt.y - s.y))
            }
            coordinator?.parent.onTouchMove(pt)
        }

        override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
            let wasTap = !activeMultiTouch && movedDist < 10
            if !activeMultiTouch {
                coordinator?.parent.onTouchUp(wasTap)
            }
            let remaining = event?.allTouches?.filter { $0.phase != .ended && $0.phase != .cancelled }.count ?? 0
            if remaining == 0 {
                activeMultiTouch = false
                startPoint = nil
            }
        }

        override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
            coordinator?.parent.onTouchUp(false)
            activeMultiTouch = false
            startPoint = nil
        }
    }

    final class Coordinator: NSObject {
        var parent: TouchpadGestureView
        private var lastPanY: CGFloat = 0

        init(parent: TouchpadGestureView) {
            self.parent = parent
        }

        @objc func handleLongPress(_ g: UILongPressGestureRecognizer) {
            if g.state == .began, let v = g.view {
                parent.onLongPress(g.location(in: v))
            }
        }

        @objc func handleTwoFingerTap(_ g: UITapGestureRecognizer) {
            if g.state == .ended {
                parent.onTwoFingerTap()
            }
        }

        @objc func handleTwoFingerPan(_ g: UIPanGestureRecognizer) {
            let t = g.translation(in: g.view)
            switch g.state {
            case .began:
                lastPanY = t.y
            case .changed:
                let dy = t.y - lastPanY
                lastPanY = t.y
                parent.onTwoFingerScroll(dy)
            default:
                lastPanY = 0
            }
        }

        @objc func handlePinch(_ g: UIPinchGestureRecognizer) {
            switch g.state {
            case .changed:
                parent.onPinch(g.scale, false)
            case .ended, .cancelled:
                parent.onPinch(g.scale, true)
            default:
                break
            }
        }
    }
}

// MARK: - Full Virtual Gamepad Overlay
struct GamepadOverlay: View {
    @ObservedObject var vm: SessionViewModel

    var body: some View {
        let opacity = vm.overlayOpacity
        let scale = CGFloat(vm.controlScale)

        ZStack {
            // Top triggers (LT/LB and RT/RB)
            VStack {
                HStack {
                    HStack(spacing: 8) {
                        PadHoldButton(label: "LT", width: 54 * scale, height: 34 * scale, color: PDTheme.neonPurple) { pressed in
                            vm.sendGamepadTrigger("LT", value: pressed ? 1 : 0)
                            vm.sendGamepadButton(.LT, pressed: pressed)
                        }
                        PadHoldButton(label: "LB", width: 50 * scale, height: 34 * scale, color: PDTheme.neonCyan) { pressed in
                            vm.sendGamepadButton(.LB, pressed: pressed)
                        }
                    }
                    Spacer()
                    HStack(spacing: 8) {
                        PadHoldButton(label: "RB", width: 50 * scale, height: 34 * scale, color: PDTheme.neonCyan) { pressed in
                            vm.sendGamepadButton(.RB, pressed: pressed)
                        }
                        PadHoldButton(label: "RT", width: 54 * scale, height: 34 * scale, color: PDTheme.neonPurple) { pressed in
                            vm.sendGamepadTrigger("RT", value: pressed ? 1 : 0)
                            vm.sendGamepadButton(.RT, pressed: pressed)
                        }
                    }
                }
                .padding(.horizontal, 28)
                .padding(.top, 52)
                Spacer()
            }

            // Bottom left/right sticks, D-Pad, ABXY, Start/Select
            VStack {
                Spacer()
                HStack(alignment: .bottom) {
                    // Left side: L-Stick + D-Pad
                    VStack(spacing: 12) {
                        DPadView(scale: scale) { btn, pressed in
                            vm.sendGamepadButton(btn, pressed: pressed)
                        }
                        AnalogStickView(size: 112 * scale, label: "L") { x, y in
                            vm.sendGamepadStick("left", x: x, y: y)
                        }
                    }
                    .padding(.leading, 24)

                    Spacer()

                    // Center Start / Select
                    HStack(spacing: 14) {
                        PadHoldButton(label: "SEL", width: 52 * scale, height: 30 * scale, color: PDTheme.steelMuted) { pressed in
                            vm.sendGamepadButton(.SELECT, pressed: pressed)
                        }
                        PadHoldButton(label: "STR", width: 52 * scale, height: 30 * scale, color: PDTheme.steelMuted) { pressed in
                            vm.sendGamepadButton(.START, pressed: pressed)
                        }
                    }
                    .padding(.bottom, 10)

                    Spacer()

                    // Right side: ABXY + R-Stick
                    VStack(spacing: 12) {
                        AbxyDiamondView(scale: scale) { btn, pressed in
                            vm.sendGamepadButton(btn, pressed: pressed)
                        }
                        AnalogStickView(size: 112 * scale, label: "R") { x, y in
                            vm.sendGamepadStick("right", x: x, y: y)
                        }
                    }
                    .padding(.trailing, 72)
                }
                .padding(.bottom, 20)
            }
        }
        .opacity(opacity)
    }
}

private struct AnalogStickView: View {
    let size: CGFloat
    let label: String
    let onChange: (Float, Float) -> Void

    @State private var knobOffset: CGSize = .zero

    var body: some View {
        let radius = size * 0.42
        ZStack {
            Circle()
                .fill(PDTheme.obsidianBgElevated.opacity(0.65))
                .overlay(Circle().stroke(PDTheme.neonCyan.opacity(0.55), lineWidth: 1.5))
                .frame(width: size, height: size)

            Text(label)
                .font(.system(size: 11, weight: .bold, design: .monospaced))
                .foregroundColor(PDTheme.steelDim)

            Circle()
                .fill(PDTheme.neonCyan.opacity(0.35))
                .overlay(Circle().stroke(PDTheme.neonCyan, lineWidth: 1.5))
                .frame(width: size * 0.44, height: size * 0.44)
                .offset(knobOffset)
        }
        .frame(width: size, height: size)
        .contentShape(Circle())
        .gesture(
            DragGesture(minimumDistance: 0)
                .onChanged { value in
                    let dx = value.translation.width
                    let dy = value.translation.height
                    let dist = hypot(dx, dy)
                    let clamped = min(dist, radius)
                    let angle = atan2(dy, dx)
                    let ox = cos(angle) * clamped
                    let oy = sin(angle) * clamped
                    knobOffset = CGSize(width: ox, height: oy)
                    onChange(Float(ox / radius), Float(oy / radius))
                }
                .onEnded { _ in
                    withAnimation(.spring(response: 0.2, dampingFraction: 0.7)) {
                        knobOffset = .zero
                    }
                    onChange(0, 0)
                }
        )
    }
}

private struct AbxyDiamondView: View {
    let scale: CGFloat
    let onButton: (GamepadButton, Bool) -> Void

    var body: some View {
        let s = 44 * scale
        VStack(spacing: 4 * scale) {
            PadCircleButton(label: "Y", size: s, color: PDTheme.padFaceY) { onButton(.Y, $0) }
            HStack(spacing: 28 * scale) {
                PadCircleButton(label: "X", size: s, color: PDTheme.padFaceX) { onButton(.X, $0) }
                PadCircleButton(label: "B", size: s, color: PDTheme.padFaceB) { onButton(.B, $0) }
            }
            PadCircleButton(label: "A", size: s, color: PDTheme.padFaceA) { onButton(.A, $0) }
        }
    }
}

private struct DPadView: View {
    let scale: CGFloat
    let onButton: (GamepadButton, Bool) -> Void

    var body: some View {
        let s = 38 * scale
        VStack(spacing: 3 * scale) {
            PadHoldButton(label: "▲", width: s, height: s, color: PDTheme.iceWhite) { onButton(.DPAD_UP, $0) }
            HStack(spacing: 26 * scale) {
                PadHoldButton(label: "◀", width: s, height: s, color: PDTheme.iceWhite) { onButton(.DPAD_LEFT, $0) }
                PadHoldButton(label: "▶", width: s, height: s, color: PDTheme.iceWhite) { onButton(.DPAD_RIGHT, $0) }
            }
            PadHoldButton(label: "▼", width: s, height: s, color: PDTheme.iceWhite) { onButton(.DPAD_DOWN, $0) }
        }
    }
}

private struct PadCircleButton: View {
    let label: String
    let size: CGFloat
    let color: Color
    let onPress: (Bool) -> Void

    @State private var pressed = false

    var body: some View {
        Text(label)
            .font(.system(size: max(12, size * 0.36), weight: .bold))
            .foregroundColor(pressed ? PDTheme.obsidianBg : color)
            .frame(width: size, height: size)
            .background(pressed ? color : PDTheme.obsidianBgElevated.opacity(0.75))
            .overlay(Circle().stroke(color.opacity(0.85), lineWidth: 1.5))
            .clipShape(Circle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { _ in
                        if !pressed {
                            pressed = true
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            onPress(true)
                        }
                    }
                    .onEnded { _ in
                        pressed = false
                        onPress(false)
                    }
            )
    }
}

private struct PadHoldButton: View {
    let label: String
    let width: CGFloat
    let height: CGFloat
    let color: Color
    let onPress: (Bool) -> Void

    @State private var pressed = false

    var body: some View {
        Text(label)
            .font(.system(size: 11.5, weight: .bold))
            .foregroundColor(pressed ? PDTheme.obsidianBg : color)
            .frame(width: width, height: height)
            .background(pressed ? color : PDTheme.obsidianBgElevated.opacity(0.75))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(color.opacity(0.65), lineWidth: 1.2))
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { _ in
                        if !pressed {
                            pressed = true
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            onPress(true)
                        }
                    }
                    .onEnded { _ in
                        pressed = false
                        onPress(false)
                    }
            )
    }
}

// MARK: - Custom Controls Overlay + Editor Sheet
struct CustomControlsOverlay: View {
    @ObservedObject var vm: SessionViewModel
    @ObservedObject var store: AppStore

    @State private var editingButton: CustomButtonItem?
    @State private var showEditorSheet = false

    var body: some View {
        GeometryReader { geo in
            ZStack {
                ForEach(store.customButtons) { item in
                    CustomActionButtonView(
                        item: item,
                        editMode: vm.editLayoutMode,
                        scale: CGFloat(vm.controlScale),
                        opacity: vm.overlayOpacity,
                        canvasSize: geo.size,
                        onAction: { pressed in
                            fire(item, pressed: pressed)
                        },
                        onMove: { newFracX, newFracY in
                            var list = store.customButtons
                            if let idx = list.firstIndex(where: { $0.id == item.id }) {
                                list[idx].xFraction = min(0.95, max(0.05, newFracX))
                                list[idx].yFraction = min(0.93, max(0.07, newFracY))
                                store.saveCustomButtons(list)
                            }
                        },
                        onEditTap: {
                            editingButton = item
                            showEditorSheet = true
                        }
                    )
                }

                if vm.editLayoutMode {
                    VStack {
                        Spacer()
                        Button {
                            editingButton = nil
                            showEditorSheet = true
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "plus.circle.fill")
                                Text("Новая кнопка")
                                    .font(.system(size: 13, weight: .bold))
                            }
                            .foregroundColor(PDTheme.onNeonCyan)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 10)
                            .background(PDTheme.neonCyan)
                            .clipShape(Capsule())
                        }
                        .padding(.bottom, 18)
                    }
                }
            }
        }
        .sheet(isPresented: $showEditorSheet) {
            CustomButtonEditorSheet(
                initial: editingButton,
                onSave: { updated in
                    var list = store.customButtons
                    if let idx = list.firstIndex(where: { $0.id == updated.id }) {
                        list[idx] = updated
                    } else {
                        list.append(updated)
                    }
                    store.saveCustomButtons(list)
                    showEditorSheet = false
                },
                onDelete: { target in
                    var list = store.customButtons
                    list.removeAll { $0.id == target.id }
                    store.saveCustomButtons(list)
                    showEditorSheet = false
                },
                onCancel: {
                    showEditorSheet = false
                }
            )
        }
    }

    private func fire(_ item: CustomButtonItem, pressed: Bool) {
        switch item.actionType {
        case .key:
            vm.sendKey(item.value, pressed: pressed)
        case .mouse:
            let btn: MouseButton = (item.value.lowercased() == "right") ? .right : (item.value.lowercased() == "middle" ? .middle : .left)
            vm.sendMouseButton(btn, pressed: pressed)
        case .gamepad:
            if let gb = GamepadButton(rawValue: item.value.uppercased()) {
                vm.sendGamepadButton(gb, pressed: pressed)
            }
        }
    }
}

private struct CustomActionButtonView: View {
    let item: CustomButtonItem
    let editMode: Bool
    let scale: CGFloat
    let opacity: Double
    let canvasSize: CGSize
    let onAction: (Bool) -> Void
    let onMove: (CGFloat, CGFloat) -> Void
    let onEditTap: () -> Void

    @State private var isPressed = false
    @State private var dragStart: CGPoint?

    var body: some View {
        let size = max(44, item.sizeDp * scale)
        let width = item.isCircle ? size : size * 1.45
        let posX = item.xFraction * canvasSize.width
        let posY = item.yFraction * canvasSize.height
        let accent: Color = {
            switch item.actionType {
            case .key: return PDTheme.neonCyan
            case .mouse: return PDTheme.neonPurple
            case .gamepad: return PDTheme.electricLime
            }
        }()

        Text(item.label)
            .font(.system(size: 12.5, weight: .bold))
            .foregroundColor(isPressed ? PDTheme.obsidianBg : accent)
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .frame(width: width, height: size)
            .background(isPressed ? accent : PDTheme.obsidianBgElevated.opacity(0.78))
            .overlay(
                Group {
                    if item.isCircle {
                        Circle().stroke(editMode ? PDTheme.neonAmber : accent, lineWidth: editMode ? 2 : 1.5)
                    } else {
                        RoundedRectangle(cornerRadius: 14).stroke(editMode ? PDTheme.neonAmber : accent, lineWidth: editMode ? 2 : 1.5)
                    }
                }
            )
            .clipShape(item.isCircle ? AnyShape(Circle()) : AnyShape(RoundedRectangle(cornerRadius: 14)))
            .opacity(editMode ? 0.96 : opacity)
            .position(x: posX, y: posY)
            .onTapGesture {
                if editMode { onEditTap() }
            }
            .gesture(
                DragGesture(minimumDistance: editMode ? 4 : 0)
                    .onChanged { value in
                        if editMode {
                            if dragStart == nil { dragStart = CGPoint(x: posX, y: posY) }
                            if let s = dragStart {
                                onMove((s.x + value.translation.width) / max(1, canvasSize.width),
                                       (s.y + value.translation.height) / max(1, canvasSize.height))
                            }
                        } else if !isPressed {
                            isPressed = true
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            onAction(true)
                        }
                    }
                    .onEnded { _ in
                        if editMode {
                            dragStart = nil
                        } else {
                            isPressed = false
                            onAction(false)
                        }
                    }
            )
    }
}

struct CustomButtonEditorSheet: View {
    let initial: CustomButtonItem?
    let onSave: (CustomButtonItem) -> Void
    let onDelete: (CustomButtonItem) -> Void
    let onCancel: () -> Void

    @State private var label = ""
    @State private var actionType: CustomButtonActionType = .key
    @State private var value = "e"
    @State private var sizeDp: Double = 56
    @State private var isCircle = true

    var body: some View {
        NavigationStack {
            Form {
                Section("Кнопка") {
                    TextField("Подпись (например: E, ЛКМ, FIRE)", text: $label)
                    Picker("Тип действия", selection: $actionType) {
                        Text("Клавиша").tag(CustomButtonActionType.key)
                        Text("Мышь").tag(CustomButtonActionType.mouse)
                        Text("Геймпад").tag(CustomButtonActionType.gamepad)
                    }
                    TextField("Значение (w, space, left, A…)", text: $value)
                        .autocorrectionDisabled(true)
                        .textInputAutocapitalization(.never)
                }

                Section("Внешний вид") {
                    VStack(alignment: .leading) {
                        Text("Размер: \(Int(sizeDp)) pt")
                        Slider(value: $sizeDp, in: 44...84, step: 2)
                    }
                    Toggle("Круглая форма", isOn: $isCircle)
                }

                if let existing = initial {
                    Section {
                        Button("Удалить кнопку", role: .destructive) {
                            onDelete(existing)
                        }
                    }
                }
            }
            .navigationTitle(initial == nil ? "Новая кнопка" : "Редактировать")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Отмена", action: onCancel) }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Сохранить") {
                        let cleanLabel = label.trimmingCharacters(in: .whitespaces)
                        let cleanVal = value.trimmingCharacters(in: .whitespaces)
                        guard !cleanVal.isEmpty else { return }
                        let item = CustomButtonItem(
                            id: initial?.id ?? UUID().uuidString,
                            label: cleanLabel.isEmpty ? cleanVal.uppercased() : cleanLabel,
                            actionType: actionType,
                            value: cleanVal,
                            xFraction: initial?.xFraction ?? 0.5,
                            yFraction: initial?.yFraction ?? 0.5,
                            sizeDp: CGFloat(sizeDp),
                            isCircle: isCircle
                        )
                        onSave(item)
                    }
                    .fontWeight(.bold)
                    .foregroundColor(PDTheme.neonCyan)
                }
            }
        }
        .preferredColorScheme(.dark)
        .onAppear {
            if let i = initial {
                label = i.label
                actionType = i.actionType
                value = i.value
                sizeDp = Double(i.sizeDp)
                isCircle = i.isCircle
            }
        }
    }
}
