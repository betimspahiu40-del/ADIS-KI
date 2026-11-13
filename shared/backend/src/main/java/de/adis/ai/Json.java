package de.adis.ai;

import java.util.*;

/** Strict, bounded JSON codec. No reflective object deserialization. */
public final class Json {
    private Json() {}
    public static Map<String,Object> obj(Object... pairs) {
        var m = new LinkedHashMap<String,Object>();
        for (int i=0;i<pairs.length;i+=2) m.put((String)pairs[i], pairs[i+1]);
        return m;
    }
    @SuppressWarnings("unchecked") public static Map<String,Object> map(Object o) {
        if (!(o instanceof Map)) throw new IllegalArgumentException("JSON-Objekt erwartet");
        return (Map<String,Object>)o;
    }
    @SuppressWarnings("unchecked") public static List<Object> list(Object o) {
        return o instanceof List<?> ? (List<Object>)o : new ArrayList<>();
    }
    public static String str(Map<String,Object> m,String k,String d) { return m.get(k) instanceof String s?s:d; }
    public static int integer(Map<String,Object> m,String k,int d) { return m.get(k) instanceof Number n?n.intValue():d; }
    public static boolean bool(Map<String,Object> m,String k,boolean d) { return m.get(k) instanceof Boolean b?b:d; }
    public static String write(Object o) {
        if(o==null) return "null";
        if(o instanceof String s) {
            var b=new StringBuilder("\"");
            for(char c:s.toCharArray()) switch(c) {
                case '"' -> b.append("\\\""); case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n"); case '\r' -> b.append("\\r"); case '\t' -> b.append("\\t");
                default -> { if(c<32) b.append(String.format("\\u%04x",(int)c)); else b.append(c); }
            }
            return b.append('"').toString();
        }
        if(o instanceof Boolean) return o.toString();
        if(o instanceof Number n) {
            if(!Double.isFinite(n.doubleValue())) throw new IllegalArgumentException("Ungültige Zahl");
            return n.toString();
        }
        if(o instanceof Map<?,?> m) {
            var j=new StringJoiner(",","{","}");
            m.forEach((k,v)->j.add(write(k.toString())+":"+write(v))); return j.toString();
        }
        if(o instanceof Collection<?> l) {
            var j=new StringJoiner(",","[","]"); l.forEach(v->j.add(write(v))); return j.toString();
        }
        throw new IllegalArgumentException("Nicht serialisierbarer JSON-Typ");
    }
    public static Object read(String s) {
        if(s.length()>64_000_000) throw new IllegalArgumentException("JSON zu groß");
        var p=new Parser(s); Object v=p.value(0); p.ws();
        if(p.i!=s.length()) throw new IllegalArgumentException("Daten nach JSON-Ende"); return v;
    }
    private static final class Parser {
        final String s; int i; Parser(String s){this.s=s;}
        void ws(){while(i<s.length() && " \r\n\t".indexOf(s.charAt(i))>=0)i++;}
        char take(){if(i>=s.length())throw new IllegalArgumentException("Unvollständiges JSON");return s.charAt(i++);}
        Object value(int depth) {
            if(depth>64)throw new IllegalArgumentException("JSON zu tief"); ws(); char c=take();
            if(c=='"')return string();
            if(c=='{' || c=='[') {
                boolean object=c=='{'; var m=new LinkedHashMap<String,Object>(); var l=new ArrayList<Object>(); ws();
                if(i<s.length() && s.charAt(i)==(object?'}':']')){i++;return object?m:l;}
                while(true) {
                    if(object) {ws();if(take()!='"')throw new IllegalArgumentException("Schlüssel erwartet");
                        String key=string();ws();if(take()!=':')throw new IllegalArgumentException("Doppelpunkt erwartet");
                        if(m.containsKey(key))throw new IllegalArgumentException("Doppelter JSON-Schlüssel");m.put(key,value(depth+1));
                    } else l.add(value(depth+1));
                    ws();char end=take();if(end==(object?'}':']'))break;
                    if(end!=',')throw new IllegalArgumentException("Komma erwartet");
                } return object?m:l;
            }
            i--; for(String literal:List.of("true","false","null"))if(s.startsWith(literal,i)) {
                i+=literal.length();return literal.equals("null")?null:literal.equals("true");
            }
            int start=i;while(i<s.length() && "-+0123456789.eE".indexOf(s.charAt(i))>=0)i++;
            String n=s.substring(start,i);
            if(!n.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?"))throw new IllegalArgumentException("Ungültiges JSON");
            try { if(n.contains(".")||n.contains("e")||n.contains("E")){double d=Double.parseDouble(n);if(!Double.isFinite(d))throw new NumberFormatException();return d;}return Long.valueOf(n); }
            catch(NumberFormatException e){throw new IllegalArgumentException("Zahl außerhalb des Bereichs");}
        }
        String string(){var b=new StringBuilder();while(true){char c=take();if(c=='"')return b.toString();
            if(c<32)throw new IllegalArgumentException("Steuerzeichen in String");
            if(c!='\\'){b.append(c);continue;} char e=take();switch(e){
                case '"','\\','/' -> b.append(e);case 'b'->b.append('\b');case 'f'->b.append('\f');
                case 'n'->b.append('\n');case 'r'->b.append('\r');case 't'->b.append('\t');
                case 'u'->{if(i+4>s.length())throw new IllegalArgumentException("Ungültiges Unicode");
                    try{b.append((char)Integer.parseInt(s.substring(i,i+4),16));}catch(NumberFormatException x){throw new IllegalArgumentException("Ungültiges Unicode");}i+=4;}
                default->throw new IllegalArgumentException("Ungültige Escape-Sequenz");
            }}
        }
    }
}
