import SwiftUI
import WidgetKit

private struct PlaybackEntry: TimelineEntry {
    let date = Date()
    let values: [String: String]?
}

private struct PlaybackProvider: TimelineProvider {
    func placeholder(in context: Context) -> PlaybackEntry {
        PlaybackEntry(values: ["bpm": "120", "base": "120", "percent": "100", "status": "Zatrzymany"])
    }

    func getSnapshot(in context: Context, completion: @escaping (PlaybackEntry) -> Void) {
        completion(context.isPreview ? placeholder(in: context) : PlaybackEntry(values: WidgetData.read("playback")))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<PlaybackEntry>) -> Void) {
        completion(Timeline(entries: [PlaybackEntry(values: WidgetData.read("playback"))], policy: .never))
    }
}

@available(iOS 17.0, *)
private struct PlaybackTile: View {
    let entry: PlaybackEntry
    let expanded: Bool

    private func transport(_ command: String, _ symbol: String, _ title: String) -> some View {
        Button(intent: ControlMetronome(command)) {
            Image(systemName: symbol).frame(maxWidth: .infinity, minHeight: 26)
        }
        .buttonStyle(.bordered)
        .accessibilityLabel(title)
    }

    var body: some View {
        VStack(spacing: 5) {
            HStack(spacing: 6) {
                if expanded { transport("minus", "minus", "Tempo niżej o 1 BPM") }
                VStack(spacing: 0) {
                    Text(entry.values?["bpm"] ?? "—")
                        .font(.system(.title, design: .rounded, weight: .bold)).monospacedDigit()
                        .widgetAccentable()
                    Text("BPM").font(.caption2)
                }
                .frame(maxWidth: .infinity)
                .layoutPriority(1)
                if expanded { transport("plus", "plus", "Tempo wyżej o 1 BPM") }
            }
            if let values = entry.values {
                let pending = values["pending"] == "true"
                let status = values["status"] ?? ""
                let base = expanded ? (values["base"] ?? "—") + " × " + (values["percent"] ?? "—") + "% · " : ""
                Text(base + (pending ? "Zmiana oczekuje" : "Ostatnio · " + status))
                    .font(.caption2).foregroundStyle(.secondary)
            } else {
                Text(WidgetData.file("playback") == nil ? "Brak dostępu do danych" : "Otwórz aplikację")
                    .font(.caption2)
            }
            if expanded {
                HStack(spacing: 5) {
                    ForEach(["100", "75", "50", "25"], id: \.self) { value in
                        let selected = entry.values?["percent"] == value
                        Button(intent: ControlMetronome(value)) {
                            Text((selected ? "✓ " : "") + value + "%")
                                .font(.caption.bold()).frame(maxWidth: .infinity, minHeight: 23)
                                .background(selected ? Color.accentColor.opacity(0.25) : Color.secondary.opacity(0.12),
                                            in: RoundedRectangle(cornerRadius: 6))
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(value + "%" + (selected ? ", wybrane" : ""))
                    }
                }
            }
            HStack(spacing: 8) {
                // Both commands are explicit. A delayed timeline must never turn a Stop into a Start.
                transport("start", "play.fill", "Start")
                transport("stop", "stop.fill", "Stop")
            }
        }
        .buttonBorderShape(.roundedRectangle(radius: 9))
        .controlSize(.small)
        .lineLimit(1)
        .minimumScaleFactor(0.65)
        .containerBackground(.fill.tertiary, for: .widget)
    }
}

@available(iOS 17.0, *)
struct MiniWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: WidgetKind.mini, provider: PlaybackProvider()) { entry in
            PlaybackTile(entry: entry, expanded: false)
        }
        .configurationDisplayName("Mini Metronom")
        .description("Ostatnie tempo oraz Start i Stop w aplikacji.")
        .supportedFamilies([.systemSmall])
    }
}

@available(iOS 17.0, *)
struct ControlsWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: WidgetKind.controls, provider: PlaybackProvider()) { entry in
            PlaybackTile(entry: entry, expanded: true)
        }
        .configurationDisplayName("Sterowanie metronomem")
        .description("Zmieniaj tempo i procent oraz steruj odtwarzaniem w aplikacji.")
        .supportedFamilies([.systemMedium])
    }
}
