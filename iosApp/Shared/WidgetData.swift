import AppIntents
import Combine
import Foundation

enum WidgetKind {
    static let mini = "org.openmetronome.mini"
    static let controls = "org.openmetronome.controls"
    static let statistics = "org.openmetronome.statistics"
}

enum WidgetData {
    static func file(_ channel: String) -> URL? {
        guard ["playback", "practice", "music"].contains(channel),
              let group = Bundle.main.object(forInfoDictionaryKey: "WidgetAppGroup") as? String,
              group.hasPrefix("group."),
              let directory = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)
        else { return nil }
        return directory.appendingPathComponent("widget-v1-" + channel + ".plist")
    }

    static func read(_ channel: String) -> [String: String]? {
        guard let url = file(channel), let data = try? Data(contentsOf: url), data.count <= 4096,
              let fields = try? PropertyListDecoder().decode([String: String].self, from: data),
              !fields.isEmpty else { return nil }
        return fields
    }
}

enum ControlRequest {
    @MainActor static let pending = CurrentValueSubject<String?, Never>(nil)
}

@available(iOS 17.0, *)
struct ControlMetronome: AppIntent {
    static var title: LocalizedStringResource = "Steruj metronomem"
    static var openAppWhenRun: Bool { true }
    static var isDiscoverable: Bool { false }

    @Parameter(title: "Polecenie") var command: String

    init() {}
    init(_ command: String) { self.command = command }

    @MainActor
    func perform() async throws -> some IntentResult {
        ControlRequest.pending.send(command)
        return .result()
    }
}
