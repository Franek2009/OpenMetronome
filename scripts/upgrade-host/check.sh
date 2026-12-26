# Sourced by verify-upgrade.sh. Use the same IDs across the package replacement.
probe() {
    local mode=$1 output="$upgrade_report/widgets-$1.txt"
    "${upgrade_adb[@]}" shell am instrument -w -e mode "$mode" org.openmetronome.upgradehost/.Probe | tr -d '\r' > "$output"
    grep -qx 'INSTRUMENTATION_RESULT: probe=PASS' "$output" || { cat "$output"; return 1; }
}
choose() {
    await_ui "text=\"$1\""
    tap_node "text=\"$1\""
}
seed_widgets() {
    bash scripts/upgrade-host/install.sh
    probe bind
    local type id
    for type in Statistics ActivityTemplate ActivityShortcuts; do
        id=$(sed -n "s/^INSTRUMENTATION_RESULT: $type=//p" "$upgrade_report/widgets-bind.txt")
        [[ "$id" =~ ^[1-9][0-9]*$ ]]
        "${upgrade_adb[@]}" shell am start -W -n "$release_package/.widget.WidgetConfigureActivity" --ei appWidgetId "$id"
        if [[ "$type" == Statistics ]]; then choose 'Cała aktywność'; else choose 'Koncert'; fi
        await_ui 'text="Zapisz"' true
        tap_node 'text="Zapisz"'
        await_ui 'text="Metronom"'
    done
}
check_widgets() {
    local mode=$1 file="$upgrade_report/widgets-$1.txt"
    for attempt in {1..8}; do
        probe "$mode"
        if grep -q 'StatisticsView=.*cała aktywność' "$file" &&
           grep -q 'ActivityTemplateView=.*Koncert' "$file" &&
           grep -q 'ActivityShortcutsView=.*Dodaj: Koncert' "$file" &&
           grep -q 'MiniView=.*91' "$file" && grep -q 'ControlView=.*91' "$file" &&
           grep -q 'AddActivityView=.*Dodaj' "$file"; then
            diff <(grep -E 'RESULT: [A-Za-z]+=[0-9]+$' "$upgrade_report/widgets-bind.txt" | sort) \
                 <(grep -E 'RESULT: [A-Za-z]+=[0-9]+$' "$file" | sort)
            return
        fi
        sleep 1
    done
    cat "$file"; return 1
}
seed_appearance() {
    choose 'Więcej'
    choose 'Motywy'
    choose 'Tryb'
    await_ui 'text="Zgodnie z systemem"'
    upgrade_ui="$(grep -F -A1 'text="Zgodnie z systemem"' <<< "$upgrade_ui")"
    tap_node 'checkable="true" checked="false"'
    choose 'Dzień · Kość słoniowa'
    choose '+ Stwórz motyw'
    choose 'Zapisz i użyj'
    await_ui 'text="Ustawienia"'
    choose 'Metronom'
}
check_appearance() {
    choose 'Więcej'
    choose 'Motywy'
    choose 'Tryb'
    await_ui 'text="Dzień · Mój motyw"'
    await_ui 'text="Noc · Open Green"'
    choose 'Anuluj'
    choose 'Metronom'
}
