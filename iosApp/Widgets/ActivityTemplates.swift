import AppIntents
import SwiftUI
import WidgetKit

@available(iOS 17.0, *)
struct TemplateSettings: WidgetConfigurationIntent {
    static var title: LocalizedStringResource = "Szablon aktywności"

    @Parameter(title: "Rodzaj", default: .practice) var category: ActivityCategory
    @Parameter(title: "Instrument") var instrument: String?
    @Parameter(title: "Minuty", default: 30) var minutes: Int

    var draft: ActivityDraft { ActivityDraft(category, instrument, minutes) }
}

@available(iOS 17.0, *)
struct ShortcutSettings: WidgetConfigurationIntent {
    static var title: LocalizedStringResource = "Skróty aktywności"

    @Parameter(title: "1 · Rodzaj", default: .practice) var first: ActivityCategory
    @Parameter(title: "1 · Instrument") var firstInstrument: String?
    @Parameter(title: "1 · Minuty", default: 30) var firstMinutes: Int

    @Parameter(title: "2 · Rodzaj", default: .lesson) var second: ActivityCategory
    @Parameter(title: "2 · Instrument") var secondInstrument: String?
    @Parameter(title: "2 · Minuty", default: 45) var secondMinutes: Int

    @Parameter(title: "3 · Rodzaj", default: .rehearsal) var third: ActivityCategory
    @Parameter(title: "3 · Instrument") var thirdInstrument: String?
    @Parameter(title: "3 · Minuty", default: 60) var thirdMinutes: Int

    @Parameter(title: "4 · Rodzaj", default: .other) var fourth: ActivityCategory
    @Parameter(title: "4 · Instrument") var fourthInstrument: String?
    @Parameter(title: "4 · Minuty", default: 15) var fourthMinutes: Int

    var drafts: [ActivityDraft] {
        [ActivityDraft(first, firstInstrument, firstMinutes),
         ActivityDraft(second, secondInstrument, secondMinutes),
         ActivityDraft(third, thirdInstrument, thirdMinutes),
         ActivityDraft(fourth, fourthInstrument, fourthMinutes)]
    }
}

private struct DraftEntry: TimelineEntry {
    let date = Date()
    let drafts: [ActivityDraft]
}

@available(iOS 17.0, *)
private struct TemplateProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> DraftEntry {
        DraftEntry(drafts: [ActivityDraft(.practice, nil, 30)])
    }

    func snapshot(for configuration: TemplateSettings, in context: Context) async -> DraftEntry {
        DraftEntry(drafts: [configuration.draft])
    }

    func timeline(for configuration: TemplateSettings, in context: Context) async -> Timeline<DraftEntry> {
        Timeline(entries: [DraftEntry(drafts: [configuration.draft])], policy: .never)
    }
}

@available(iOS 17.0, *)
private struct ShortcutProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> DraftEntry {
        DraftEntry(drafts: [ActivityDraft(.practice, nil, 30), ActivityDraft(.lesson, nil, 45),
                            ActivityDraft(.rehearsal, nil, 60), ActivityDraft(.other, nil, 15)])
    }

    func snapshot(for configuration: ShortcutSettings, in context: Context) async -> DraftEntry {
        DraftEntry(drafts: configuration.drafts)
    }

    func timeline(for configuration: ShortcutSettings, in context: Context) async -> Timeline<DraftEntry> {
        Timeline(entries: [DraftEntry(drafts: configuration.drafts)], policy: .never)
    }
}

@available(iOS 17.0, *)
private struct DraftButton: View {
    let draft: ActivityDraft
    var compact = false

    var body: some View {
        if draft.valid {
            Button(intent: OpenActivityForm(draft)) {
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 4) {
                        Image(systemName: "plus.circle.fill").widgetAccentable()
                        Text(draft.category.label).fontWeight(.semibold)
                    }
                    Text("\(draft.minutes) min").monospacedDigit()
                    if !draft.instrument.isEmpty {
                        Text(draft.instrument).font(.caption).foregroundStyle(.secondary).privacySensitive()
                    }
                }
                .font(compact ? .subheadline : .headline)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .padding(compact ? 5 : 2)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint("Otwiera formularz w dzienniku")
        } else {
            Text("Edytuj widget. Wpisz od 1 do 10080 minut i do 120 znaków instrumentu.")
                .font(.caption2)
        }
    }
}

@available(iOS 17.0, *)
struct TemplateWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "org.openmetronome.activity-template",
                               intent: TemplateSettings.self, provider: TemplateProvider()) { entry in
            DraftButton(draft: entry.drafts[0])
                .containerBackground(.fill.tertiary, for: .widget)
        }
        .configurationDisplayName("Szablon aktywności")
        .description("Ustaw rodzaj, instrument i czas. Przed zapisem możesz zmienić wpis.")
        .supportedFamilies([.systemSmall])
    }
}

@available(iOS 17.0, *)
struct ShortcutWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "org.openmetronome.activity-shortcuts",
                               intent: ShortcutSettings.self, provider: ShortcutProvider()) { entry in
            Grid(horizontalSpacing: 8, verticalSpacing: 6) {
                ForEach(0..<2, id: \.self) { row in
                    GridRow {
                        ForEach(0..<2, id: \.self) { column in
                            DraftButton(draft: entry.drafts[2 * row + column], compact: true)
                                .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))
                        }
                    }
                }
            }
            .containerBackground(.fill.tertiary, for: .widget)
        }
        .configurationDisplayName("Skróty aktywności")
        .description("Cztery niezależne skróty do formularza aktywności.")
        .supportedFamilies([.systemMedium])
    }
}
