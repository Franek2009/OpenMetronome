import Foundation
import MetronomeUI
import WidgetKit

final class WidgetPublisher: NSObject, AppleWidgetSink {
    private var needsPlayback = false
    private static let queue = DispatchQueue(label: "org.openmetronome.widget-files", qos: .utility)

    @MainActor
    static func connect(_ instrument: AppleInstrument) {
        #if targetEnvironment(simulator)
        // The isolated UI test must never access the application group.
        if CommandLine.arguments.contains(where: { $0.hasPrefix("--ui-test-id=") }) { return }
        #endif
        guard WidgetData.file("playback") != nil else { return }
        WidgetCenter.shared.getCurrentConfigurations { result in
            guard case .success(let widgets) = result else { return }
            let statistics = widgets.contains { $0.kind == WidgetKind.statistics }
            let playback = widgets.contains { $0.kind == WidgetKind.mini || $0.kind == WidgetKind.controls }
            let sink = WidgetPublisher()
            sink.needsPlayback = playback
            DispatchQueue.main.async {
                instrument.connectWidgets(sink: sink, statistics: statistics)
            }
        }
    }

    func publish(channel: String, values: [String: String]) {
        if channel == "playback" && !needsPlayback { return }
        Self.queue.async {
            guard let url = WidgetData.file(channel), (WidgetData.read(channel) ?? [:]) != values else { return }
            do {
                let data = try PropertyListEncoder().encode(values)
                guard data.count <= 4096 else { return }
                try data.write(to: url, options: .atomic)
            } catch {
                // A failed refresh must not affect playback or the journal.
                return
            }
            if channel == "playback" {
                WidgetCenter.shared.reloadTimelines(ofKind: WidgetKind.mini)
                WidgetCenter.shared.reloadTimelines(ofKind: WidgetKind.controls)
            } else {
                WidgetCenter.shared.reloadTimelines(ofKind: WidgetKind.statistics)
            }
        }
    }
}
