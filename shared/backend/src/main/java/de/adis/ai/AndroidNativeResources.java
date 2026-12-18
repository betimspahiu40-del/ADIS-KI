package de.adis.ai;

import com.sun.source.tree.CompilationUnitTree;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;
import org.xml.sax.Attributes;

/** Native projects have no Gradle dependencies or generated resources.
 * Resolve references after parsing ALL configurations, including values aliases. */
final class AndroidNativeResources {
    private static final String ANDROID="http://schemas.android.com/apk/res/android";
    private static final Pattern FILE=Pattern.compile("res/([a-z_]+)(?:-[^/]+)?/([a-zA-Z0-9_]+)(?:\\.9)?\\.[^/]+");
    private static final Pattern REF=Pattern.compile("@(drawable|mipmap|color|dimen|anim|animator|integer|bool|font|interpolator|menu|xml|layout|string|style|array|plurals)/([a-zA-Z0-9_.]+)");
    private final Set<String> defined=new HashSet<>();
    private final Map<String,String> referenced=new TreeMap<>();
    private final Set<String> hiddenText=new LinkedHashSet<>();

    void file(String path) {
        var match=FILE.matcher(path);
        if(match.matches()&&!match.group(1).equals("values"))
            defined.add("@"+match.group(1)+"/"+match.group(2));
    }

    void element(String path,String type,Attributes attrs,int depth,boolean values) {
        if(values&&depth==1){
            var name=attrs.getValue("name");
            var resource=switch(type){
                case "item" -> attrs.getValue("type");
                case "integer-array","string-array" -> "array";
                default -> type;
            };
            if(name!=null&&resource!=null)defined.add("@"+resource+"/"+name);
        }
        // Only flag literal opaque matches on the same text view. A selector,
        // transparency or an inherited background needs a real device check.
        if(!path.startsWith("res/layout")||!Set.of("TextView","EditText","Button").contains(type))return;
        String bg=opaque(attrs.getValue(ANDROID,"background"));
        if(!bg.isEmpty()&&bg.equals(opaque(attrs.getValue(ANDROID,"textColor"))))
            hiddenText.add(path+" ("+Objects.toString(attrs.getValue(ANDROID,"id"),type)+")");
    }

    private static String opaque(String value){
        if(value==null)return "";
        String s=value.toLowerCase(Locale.ROOT);
        if(s.equals("@android:color/white"))return "#ffffff";
        if(s.equals("@android:color/black"))return "#000000";
        if(s.matches("#ff[0-9a-f]{6}"))return "#"+s.substring(3);
        if(s.matches("#[0-9a-f]{3}"))return s.replaceAll("([0-9a-f])","$1$1");
        return s.matches("#[0-9a-f]{6}")?s:"";
    }

    void reference(String path,String value) {
        if((path.startsWith("res/")||path.equals("AndroidManifest.xml"))&&!path.startsWith("res/raw")
            &&REF.matcher(value).matches())referenced.putIfAbsent(value,path);
    }

    void check() throws IOException {
        var errors=new ArrayList<String>();
        referenced.forEach((key,path)->{
            if(!defined.contains(key)&&errors.size()<10)errors.add(path+" → "+key);
        });
        if(!errors.isEmpty())throw new IOException("Fehlende lokale Android-Ressourcen: "+String.join(", ",errors)+
            ". Lege alle fehlenden Ressourcen in res/ an oder ersetze die Referenzen gemeinsam mit android_project_write_batch. "+
            "Für Farben direkt #RRGGBB verwenden. Keine erfundenen @android:color-Namen. Noch keine APK gebaut.");
        if(!hiddenText.isEmpty())throw new IOException("Text und Hintergrund sind identisch: "+
            String.join(", ",hiddenText.stream().limit(6).toList())+
            ". Setze kontrastreiche Text- und Hintergrundfarben direkt am betroffenen Element.");
    }

    static void checkImports(List<CompilationUnitTree> sources) throws IOException {
        Set<String> local=new HashSet<>();
        for(var unit:sources)for(var type:unit.getTypeDecls()){
            if(type instanceof com.sun.source.tree.ClassTree cls){
                String pkg=unit.getPackageName()+".";
                local.add(pkg+cls.getSimpleName());
                local.add(pkg+"*");
            }
        }
        for(var unit:sources)for(var declaration:unit.getImports()){
            String name=declaration.getQualifiedIdentifier().toString();
            if((name.startsWith("androidx.")||name.startsWith("com.google.android.material.")) &&
               !local.contains(name)&&local.stream().noneMatch(type->name.startsWith(type+".")))
                throw new IOException("Native Android-Vorlage ohne externe Bibliotheken: "+name+
                    " fehlt. Verwende android.app.Activity und android.widget.* ohne AndroidX oder Material-Import.");
        }
    }
}
