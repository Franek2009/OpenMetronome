import AppIntents
import SwiftUI
import WidgetKit

@available(iOS 17.0, *)
struct StatisticsSettings: WidgetConfigurationIntent {
    static var title: LocalizedStringResource = "Statystyki ćwiczeń"

    @Parameter(title: "Cała aktywność", default: false) var music: Bool
    @Parameter(title: "Seria", default: true) var streak: Bool
    @Parameter(title: "Czas tygodnia", default: true) var week: Bool
    @Parameter(title: "Aktywne dni", default: true) var active: Bool
    @Parameter(title: "Wykres", default: true) var chart: Bool
}

@available(iOS 17.0, *)
private struct StatisticsEntry: TimelineEntry {
    let date: Date
    let settings: StatisticsSettings
    let values: [String: String]?
}

@available(iOS 17.0, *)
private struct StatisticsProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> StatisticsEntry {
        StatisticsEntry(date: Date(), settings: StatisticsSettings(), values: [
            "today": "1800000", "week": "5400000", "streak": "2", "active": "3", "chart": "50,0,100,50,0,0,0",
        ])
    }

    private func entries(_ settings: StatisticsSettings) -> [StatisticsEntry] {
        let now = Date()
        let unavailable = StatisticsEntry(date: now, settings: settings, values: nil)
        guard let values = WidgetData.read(settings.music ? "music" : "practice"),
              let ms = Double(values["until"] ?? "") else { return [unavailable] }
        let expiry = Date(timeIntervalSince1970: ms / 1_000)
        guard expiry > now else { return [unavailable] }
        // Never label yesterday's totals as today's after a day boundary or a zone transition.
        return [StatisticsEntry(date: now, settings: settings, values: values),
                StatisticsEntry(date: expiry, settings: settings, values: nil)]
    }

    func snapshot(for configuration: StatisticsSettings, in context: Context) async -> StatisticsEntry {
        context.isPreview ? placeholder(in: context) : entries(configuration)[0]
    }

    func timeline(for configuration: StatisticsSettings, in context: Context) async -> Timeline<StatisticsEntry> {
        Timeline(entries: entries(configuration), policy: .never)
    }
}

@available(iOS 17.0, *)
private struct StatisticsTile: View {
    let entry: StatisticsEntry

    private func duration(_ milliseconds: String?) -> String {
        let ms = Int64(milliseconds ?? "") ?? 0
        if ms > 0 && ms < 60_000 { return "< 1 min" }
        let minutes = ms / 60_000
        return minutes < 60 ? "\(minutes) min" : "\(minutes / 60) h \(minutes % 60) min"
    }

    private func chart(_ values: String) -> some View {
        let heights = values.split(separator: ",").compactMap { Int($0) }
        let days = ["Pn", "Wt", "Śr", "Cz", "Pt", "So", "Nd"]
        return HStack(alignment: .bottom, spacing: 4) {
            ForEach(days.indices, id: \.self) { index in
                let height = heights.indices.contains(index) ? min(100, max(0, heights[index])) : 0
                VStack(spacing: 3) {
                    Capsule()
                        .fill(height == 0 ? Color.secondary.opacity(0.3) : Color.accentColor)
                        .frame(width: 8, height: max(2, CGFloat(height) * 0.53))
                    Text(days[index]).font(.caption2)
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("\(days[index]) · \(height)% najdłuższego dnia")
            }
        }
    }

    var body: some View {
        let options = entry.settings
        VStack(alignment: .leading, spacing: 4) {
            Text(options.music ? "Dzisiaj · cała aktywność" : "Dzisiaj · metronom")
                .font(.caption.weight(.semibold))
            if let fields = entry.values {
                HStack {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(duration(fields["today"])).font(.title2.bold()).monospacedDigit().widgetAccentable()
                        if fields["hasData"] == "false" {
                            Text("Brak danych")
                        } else {
                            if options.week { Text("Tydzień · " + duration(fields["week"])) }
                            if options.streak { Text("Seria · " + (fields["streak"] ?? "0")) }
                            if options.active {
                                let active = fields["active"] ?? "0"
                                if let goal = fields["goal"], !goal.isEmpty {
                                    Text("Cel · " + active + "/" + goal)
                                } else {
                                    Text("Aktywne dni · " + active)
                                }
                            }
                        }
                    }
                    .font(.caption)
                    .layoutPriority(1)
                    Spacer(minLength: 0)
                    if options.chart, let bars = fields["chart"] { chart(bars) }
                }
                .privacySensitive()
            } else if WidgetData.file("practice") == nil {
                Text("Brak dostępu do wspólnych danych. Otwórz dziennik.").font(.subheadline)
            } else {
                Text("Otwórz dziennik, aby odświeżyć dane.").font(.subheadline)
            }
        }
        .minimumScaleFactor(0.7)
        .frame(maxWidth: .infinity, alignment: .leading)
        .widgetURL(options.music ? WidgetDestination.music.url : WidgetDestination.practice.url)
        .containerBackground(.fill.tertiary, for: .widget)
    }
}

@available(iOS 17.0, *)
struct StatisticsWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: WidgetKind.statistics, intent: StatisticsSettings.self,
                               provider: StatisticsProvider()) { entry in
            StatisticsTile(entry: entry)
        }
        .configurationDisplayName("Statystyki ćwiczeń")
        .description("Dzisiejszy czas, seria i tydzień metronomu lub całej aktywności.")
        .supportedFamilies([.systemMedium])
    }
}
