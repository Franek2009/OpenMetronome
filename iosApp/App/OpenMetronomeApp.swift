import MetronomeUI
import SwiftUI
import UIKit

@main
struct OpenMetronomeApp: App {
    var body: some Scene {
        WindowGroup {
            InstrumentView().ignoresSafeArea()
        }
    }
}

private struct InstrumentView: UIViewControllerRepresentable {
    @Environment(\.scenePhase) private var phase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeCoordinator() -> AppleInstrument {
        #if targetEnvironment(simulator)
        let testId = CommandLine.arguments.first { $0.hasPrefix("--ui-test-id=") }
            .map { String($0.dropFirst("--ui-test-id=".count)) }
        return AppleInstrument(nativeAudio: false, testId: testId)
        #else
        return AppleInstrument(nativeAudio: true, testId: nil)
        #endif
    }

    func makeUIViewController(context: Context) -> UIViewController {
        context.coordinator.controller()
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {
        context.coordinator.update(active: phase == .active, reduceMotion: reduceMotion)
    }
}
