import SwiftUI
import WidgetKit

private struct ActivityEntry: TimelineEntry {
    let date = Date()
}

private struct ActivityProvider: TimelineProvider {
    func placeholder(in context: Context) -> ActivityEntry { ActivityEntry() }

    func getSnapshot(in context: Context, completion: @escaping (ActivityEntry) -> Void) {
        completion(ActivityEntry())
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ActivityEntry>) -> Void) {
        completion(Timeline(entries: [ActivityEntry()], policy: .never))
    }
}

private struct ActivityTile: View {
    @Environment(\.colorScheme) private var colorScheme

    private var backgroundColor: Color {
        colorScheme == .dark ? Color(red: 0.07, green: 0.14, blue: 0.12)
            : Color(red: 0.91, green: 0.97, blue: 0.93)
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Image(systemName: "plus.circle.fill")
                    .font(.title)
                    .foregroundStyle(colorScheme == .dark ? Color.mint : Color(red: 0.06, green: 0.36, blue: 0.24))
                    .widgetAccentable()
                Spacer(minLength: 4)
                Image(systemName: "music.note.list").foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            Text("Dodaj aktywność")
                .font(.headline)
                .minimumScaleFactor(0.7)
                .lineLimit(2)
                .layoutPriority(1)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Dodaj aktywność w OpenMetronome")
        .widgetURL(WidgetDestination.addActivity.url)
    }

    @ViewBuilder var body: some View {
        if #available(iOS 17.0, *) {
            content.containerBackground(for: .widget) { backgroundColor }
        } else {
            content.padding().background(backgroundColor)
        }
    }
}

@main
struct JournalWidgets: WidgetBundle {
    var body: some Widget {
        ActivityWidget()
        if #available(iOS 17.0, *) {
            TemplateWidget()
            ShortcutWidget()
            StatisticsWidget()
            MiniWidget()
            ControlsWidget()
        }
    }
}

struct ActivityWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "org.openmetronome.add-activity", provider: ActivityProvider()) { _ in
            ActivityTile()
        }
        .configurationDisplayName("Dodaj aktywność")
        .description("Otwiera formularz w dzienniku. Wpis zapisujesz w aplikacji.")
        .supportedFamilies([.systemSmall])
    }
}
