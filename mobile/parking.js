// Tasker JavaScriptlet, après Get Location v2 dans la tâche de sortie Bluetooth.
(function () {
    function number(value, min, max) {
        if (typeof value !== "string" && typeof value !== "number") return null;
        if (String(value).trim() === "") return null;
        var n = Number(value);
        return isFinite(n) && n >= min && n <= max ? n : null;
    }
    var lat = number(typeof gl_latitude === "undefined" ? null : gl_latitude, -90, 90);
    var lon = number(typeof gl_longitude === "undefined" ? null : gl_longitude, -180, 180);
    var accuracy = number(typeof gl_accuracy === "undefined" ? null : gl_accuracy, 0, Infinity);
    setLocal("parking_body", "");
    if (lat === null || lon === null) return;
    var point = {
        user: global("CheckLocUser"),
        label: "Stationnement",
        status: "one",
        latitude: lat,
        longitude: lon
    };
    if (!point.user) return;
    if (typeof bt_event === "string" && bt_event) {
        var event = JSON.parse(bt_event);
        point.bluetooth = {
            name: event.bluetooth_name,
            disconnected_at: event.disconnected_at
        };
    }
    if (accuracy !== null) point.accuracy = accuracy;
    setLocal("parking_body", JSON.stringify(point));
})();
