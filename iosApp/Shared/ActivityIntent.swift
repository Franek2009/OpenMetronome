import AppIntents
import Combine
import Foundation

// Raw values are the names of MusicActivityKind in the shared model.
enum ActivityCategory: String, AppEnum {
    case practice = "INDIVIDUAL_PRACTICE"
    case lesson = "LESSON"
    case rehearsal = "ENSEMBLE_REHEARSAL"
    case concert = "CONCERT"
    case other = "OTHER"

    static var typeDisplayRepresentation: TypeDisplayRepresentation = "Rodzaj aktywności"
    static var caseDisplayRepresentations: [ActivityCategory: DisplayRepresentation] = [
        .practice: "Ćwiczenie", .lesson: "Lekcja", .rehearsal: "Próba", .concert: "Koncert", .other: "Inne",
    ]

    var label: String {
        switch self {
        case .practice: return "Ćwiczenie"
        case .lesson: return "Lekcja"
        case .rehearsal: return "Próba"
        case .concert: return "Koncert"
        case .other: return "Inne"
        }
    }
}

struct ActivityDraft: Sendable {
    let category: ActivityCategory
    let instrument: String
    let minutes: Int

    init(_ category: ActivityCategory, _ instrument: String?, _ minutes: Int) {
        self.category = category
        self.instrument = (instrument ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        self.minutes = minutes
    }

    var valid: Bool { (1...10_080).contains(minutes) && instrument.utf16.count <= 120 }

    // One window. Retain the latest request in memory if the intent starts the host before its view exists.
    @MainActor static let pending = CurrentValueSubject<ActivityDraft?, Never>(nil)
}

@available(iOS 17.0, *)
struct OpenActivityForm: AppIntent {
    static var title: LocalizedStringResource = "Otwórz formularz aktywności"
    static var openAppWhenRun: Bool { true }
    static var isDiscoverable: Bool { false }

    @Parameter(title: "Rodzaj") var category: ActivityCategory
    @Parameter(title: "Instrument") var instrument: String?
    @Parameter(title: "Minuty") var minutes: Int

    init() {}

    init(_ draft: ActivityDraft) {
        category = draft.category
        instrument = draft.instrument
        minutes = draft.minutes
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        let draft = ActivityDraft(category, instrument, minutes)
        if draft.valid { ActivityDraft.pending.send(draft) }
        return .result()
    }
}
