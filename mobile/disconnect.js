// Première action de la tâche de sortie, avant toute attente GPS.
(function () {
    var event = {
        disconnected_at: new Date().toISOString(),
        user: global("CheckLocUser"),
        bluetooth_name: global("CheckLocBluetooth") || "inconnu"
    };
    var line = JSON.stringify(event);
    setLocal("bt_event", line);
    writeFile("Tasker/checkloc-bluetooth.log", line + "\n", true);
})();
