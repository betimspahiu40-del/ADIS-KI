package de.adis.ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Map public tool names onto the existing consent-bound Windows runner. */
final class DesktopComputerTools {
    private record Tool(String name, String action, String description, Map<String, Object> schema) {}

    private static final List<Tool> TOOLS = List.of(
        new Tool("computer_screenshot", "screenshot.capture", "Erfasst eine Aufnahme der freigegebenen Ansicht.", ToolRegistry.schema()),
        new Tool("computer_get_windows", "windows.list", "Listet sichtbare Fenster der freigegebenen Sitzung.", ToolRegistry.schema()),
        new Tool("computer_click", "mouse.click", "Klickt auf Pixelkoordinaten der letzten Aufnahme.", point()),
        new Tool("computer_double_click", "mouse.click", "Doppelklickt auf Pixelkoordinaten der letzten Aufnahme.", point()),
        new Tool("computer_right_click", "mouse.click", "Rechtsklickt auf Pixelkoordinaten der letzten Aufnahme.", point()),
        new Tool("computer_move_mouse", "mouse.move", "Bewegt die Maus zu Pixelkoordinaten der letzten Aufnahme.", point()),
        new Tool("computer_type", "keyboard.type", "Tippt Text ins freigegebene Fenster.", ToolRegistry.schema("text", "string")),
        new Tool("computer_keypress", "keyboard.shortcut", "Sendet eine freigegebene Taste oder Tastenkombination.",
            ToolRegistry.schema("key", "string")),
        new Tool("computer_scroll", "mouse.scroll", "Scrollt an der Position x,y. Positives delta scrollt nach oben.",
            ToolRegistry.schema("x", "integer", "y", "integer", "delta", "integer")),
        new Tool("computer_drag", "mouse.drag", "Zieht vom Startpunkt x,y zum Endpunkt x2,y2 in der Aufnahme.",
            ToolRegistry.schema("x", "integer", "y", "integer", "x2", "integer", "y2", "integer"))
    );

    private static Map<String, Object> point() {
        return ToolRegistry.schema("x", "integer", "y", "integer");
    }

    static List<Object> definitions() {
        var result = new ArrayList<Object>();
        for (var tool : TOOLS) {
            result.add(Json.obj("type", "function", "function", Json.obj(
                "name", tool.name(), "description", tool.description(), "parameters", tool.schema())));
        }
        return result;
    }

    static boolean has(String name) { return TOOLS.stream().anyMatch(tool -> tool.name().equals(name)); }

    static Map<String, Object> request(String name, Object input) {
        var tool = TOOLS.stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
        ToolRegistry.validate(tool.schema(), input, 0);
        var args = new LinkedHashMap<>(Json.map(input));
        if (name.equals("computer_double_click")) args.put("count", 2);
        if (name.equals("computer_right_click")) args.put("button", "right");
        return Json.obj("action", tool.action(), "arguments", args);
    }
}
