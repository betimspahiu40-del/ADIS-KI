package de.adis.ai;

import java.util.*;

/** Convert a model-planned polyline into ordinary, individually verified Paint drags. */
final class PaintPath {
    private PaintPath() {}
    private static final int MAX_POINTS = 17;

    static Map<String,Object> definition() {
        var pixel = Json.obj("type","integer","minimum",0);
        var point = Json.obj("type","object","properties",Json.obj("x",pixel,"y",pixel),
                "required",List.of("x","y"),"additionalProperties",false);
        var points = Json.obj("type","array","items",point,"minItems",2,"maxItems",MAX_POINTS);
        return Json.obj("type","function","function",Json.obj("name","paint_path",
                "description","Zeichnet einen Linienzug in Paint durch 2 bis 17 Punkte der sichtbaren Leinwand. Zum Schließen den Startpunkt am Ende wiederholen.",
                "parameters",Json.obj("type","object","properties",Json.obj("points",points),
                        "required",List.of("points"),"additionalProperties",false)));
    }

    static List<Map<String,Object>> plan(Object input, Map<String,Object> canvas) {
        ToolRegistry.validate(Json.map(Json.map(definition().get("function")).get("parameters")),input,0);
        var points = Json.list(Json.map(input).get("points"));
        if (points.size()<2 || points.size()>MAX_POINTS) throw new IllegalArgumentException("2 bis 17 Punkte pro Linienzug verwenden.");
        long left=Json.integer(canvas,"x",-1), top=Json.integer(canvas,"y",-1);
        long width=Json.integer(canvas,"width",0), height=Json.integer(canvas,"height",0);
        if (left<0 || top<0 || width<=0 || height<=0) throw new IllegalArgumentException("Mit paint_frame zuerst die sichtbare Leinwand erfassen.");
        var commands = new ArrayList<Map<String,Object>>();
        var used = new HashSet<String>();
        int x=-1,y=-1;
        // Check the whole path before sending any input. Desktop rechecks UI bounds per drag.
        for (Object point:points) {
            long px=((Number)Json.map(point).get("x")).longValue(), py=((Number)Json.map(point).get("y")).longValue();
            if (px<left || py<top || px>=left+width || py>=top+height || px>Integer.MAX_VALUE || py>Integer.MAX_VALUE)
                throw new IllegalArgumentException("Punkt außerhalb der Leinwand. "+bounds(canvas));
            int nx=(int)px, ny=(int)py;
            if (x>=0) {
                var args=Json.obj("x",x,"y",y,"x2",nx,"y2",ny,"windowApp","Paint");
                if ((nx==x && ny==y) || !used.add(key(args)))
                    throw new IllegalArgumentException("Doppelte Punkte oder übermalte Strecken im Linienzug vermeiden.");
                commands.add(args);
            }
            x=nx;
            y=ny;
        }
        return commands;
    }

    static String key(Map<String,Object> segment) {
        String a=segment.get("x")+","+segment.get("y");
        String b=segment.get("x2")+","+segment.get("y2");
        return a.compareTo(b)<0 ? a+"-"+b : b+"-"+a;
    }

    static String bounds(Map<String,Object> canvas) {
        int x=Json.integer(canvas,"x",0),y=Json.integer(canvas,"y",0);
        return "Sichtbare Leinwand: x "+x+" bis "+(x+Json.integer(canvas,"width",1)-1)
                +", y "+y+" bis "+(y+Json.integer(canvas,"height",1)-1)+".";
    }
}
