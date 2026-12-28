import Combine
import MetronomeUI
import SwiftUI
import UIKit

@main
struct OpenMetronomeApp: App {
    var body: some Scene {
        WindowGroup {
            InstrumentWindow()
        }
    }
}

private func makeInstrument() -> AppleInstrument {
    #if targetEnvironment(simulator)
    let testId = CommandLine.arguments.first { $0.hasPrefix("--ui-test-id=") }
        .map { String($0.dropFirst("--ui-test-id=".count)) }
    return AppleInstrument(nativeAudio: false, testId: testId)
    #else
    return AppleInstrument(nativeAudio: true, testId: nil)
    #endif
}

private struct InstrumentWindow: View {
    @Environment(\.scenePhase) private var phase
    @State private var instrument = makeInstrument()

    var body: some View {
        InstrumentView(instrument: instrument)
            .ignoresSafeArea()
            .onAppear { WidgetPublisher.connect(instrument) }
            .onChange(of: phase) { phase in
                if phase == .active { WidgetPublisher.connect(instrument) }
            }
            .onReceive(ControlRequest.pending) { command in
                guard let command else { return }
                ControlRequest.pending.send(nil)
                instrument.requestControl(command: command)
            }
            .onReceive(ActivityDraft.pending) { draft in
                guard let draft else { return }
                ActivityDraft.pending.send(nil)
                instrument.requestActivityTemplate(category: draft.category.rawValue,
                                                   instrument: draft.instrument, minutes: Int32(draft.minutes))
            }
            .onOpenURL { url in
                switch WidgetDestination(rawValue: url.absoluteString) {
                case .addActivity: instrument.requestNewActivity()
                case .practice: instrument.requestStatistics(music: false)
                case .music: instrument.requestStatistics(music: true)
                case nil: break
                }
            }
    }
}

private struct InstrumentView: UIViewControllerRepresentable {
    let instrument: AppleInstrument
    @Environment(\.scenePhase) private var phase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeUIViewController(context: Context) -> UIViewController {
        instrument.controller()
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {
        instrument.update(active: phase == .active, reduceMotion: reduceMotion)
    }
}
