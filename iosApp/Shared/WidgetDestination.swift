import Foundation

// Links may navigate or request an empty form. No journal content or commands.
enum WidgetDestination: String {
    case addActivity = "openmetronome://widget/add-activity"

    case music = "openmetronome://widget/music"
    case practice = "openmetronome://widget/practice"

    var url: URL? { URL(string: rawValue) }
}
