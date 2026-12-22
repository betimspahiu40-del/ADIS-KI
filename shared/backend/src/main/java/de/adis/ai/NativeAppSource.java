package de.adis.ai;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;

/** UI primitives for new, standalone SDK apps. The model supplies the actual behavior. */
record NativeAppSource(String title, String subtitle, String accent, String implementation) {
    static Map<String,Object> schema() {
        return ToolRegistry.schema("title","string","subtitle","string","accent","string","implementation","string");
    }

    static final String INSTRUCTIONS = """
        Entwickle eine funktionierende native Offline-App für den folgenden Auftrag. Wähle bei freier Wahl
        einen konkreten nützlichen Zweck, einen kurzen Namen und echte Interaktionen mit speicherbarem Ergebnis.
        Setze die Wünsche des Nutzers um. Keine Platzhalter, Willkommensseite, Demo oder vorgetäuschten Funktionen.
        Antworte als JSON: title = App-Name, subtitle = eine kurze Erklärung, accent = helle Farbe #RRGGBB,
        implementation = kompilierbarer Java-8-Quelltext INNERHALB der bereits vorhandenen Klasse MainActivity.
        Beginne mit void build() { ... } und implementiere alle weiteren benötigten Methoden und Felder.
        Kein package, keine imports, keine äußere Klasse, kein onCreate, kein setContentView, keine XML oder R.*.
        Die Activity zeigt Titel und Untertitel bereits auf einem dunklen, scrollbaren Bildschirm an.
        Beginne die Oberfläche direkt mit den Funktionen. Wiederhole weder Titel noch Einleitung.
        In build() stehen diese fertigen Felder und Helfer zur Verfügung (nicht neu deklarieren):
        LinearLayout root (vertikal), SharedPreferences prefs, int accent, int dp(int).
        LinearLayout card(LinearLayout parent) fügt eine runde vertikale Karte zum parent hinzu.
        TextView text(LinearLayout parent, String value, int sp) fügt gut lesbaren Text hinzu.
        EditText field(LinearLayout parent, String hint) fügt ein Eingabefeld hinzu.
        Button button(LinearLayout parent, String label) fügt einen großen farbigen Button hinzu.
        Für eine Liste zum Abhaken verwende checklist(root, Hinweis, HinzufügenText, LeerFehler, ErledigtText).
        Übergib die vier gewünschten Beschriftungen als Java-Strings. Die Methode erstellt selbst Eingabefeld,
        Hinzufügen-Button, Validierung, antippbare Karten mit Häkchen, Fortschritt, Speichern und Wiederherstellen.
        Kein zweites Eingabefeld oder eigene Listener dafür schreiben. Verwende sie nur bei passenden Aufgaben.
        Die Helfer fügen die View schon ein. Verwende nie ein zweites addView für dieselbe View.
        Gruppiere verwandte Elemente mit card(root). Nutze einen großen Ergebniswert und eine aufgeräumte Hierarchie.
        Die Helfer gestalten Kontraste und runde Ecken. Überschreibe Hintergrund- und Textfarben nicht.
        Nutze native setOnClickListener(v -> {...}) für echte Aktionen und aktualisiere die sichtbaren Werte.
        Speichere Nutzerdaten mit prefs.edit()...apply() und lade sie beim Start. Prüfe leere/falsche Eingaben.
        Verändere in Lambdas nur Felder, keine lokalen Variablen. Keine blockierenden Aufrufe.
        Nur SDK ab API 26, kein AndroidX oder AppCompat. Vorhandene Imports: android.app.Activity,
        android.content.*, android.graphics.*, android.graphics.drawable.*, android.os.*, android.view.*,
        android.widget.*, android.text.*, java.util.*, org.json.*. Verwende sonst vollqualifizierte Namen.
        """;

    static NativeAppSource parse(Map<String,Object> data, String name) {
        String title = name.isBlank() ? Json.str(data,"title","").strip() : name;
        String subtitle = Json.str(data,"subtitle","").strip();
        String accent = Json.str(data,"accent","").strip();
        String code = Json.str(data,"implementation","").strip();
        if (title.isBlank() || title.length()>64 || subtitle.length()>180 ||
                (title+subtitle).chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Kurzen App-Namen und Untertitel ohne Zeilenumbrüche verwenden.");
        if (!accent.matches("#[\\da-fA-F]{6}")) accent = "#83E5CD";
        int rgb = Integer.parseInt(accent.substring(1),16);
        if ((rgb>>16)*299 + (rgb>>8 & 255)*587 + (rgb & 255)*114 < 137000) accent = "#83E5CD";
        if (code.length()>48000 || !code.matches("(?s).*\\bvoid\\s+build\\s*\\(\\s*\\)\\s*\\{.*")
                || code.matches("(?s).*(?:\\x60{3}|\\bandroidx\\.|\\bAppCompatActivity\\b|\\bR\\.|\\bsetContentView\\s*\\(|\\bclass\\s+MainActivity\\b).*"))
            throw new IllegalArgumentException("Nur void build() und Hilfsmethoden innerhalb der Activity liefern. Ausschließlich SDK und vorhandene Helfer verwenden.");
        if (!code.matches("(?s).*\\b(?:setOn\\w+Listener|addTextChangedListener|checklist)\\s*\\(.*"))
            throw new IllegalArgumentException("Eine echte Bedienfunktion mit Listener fehlt. Die App muss auf Eingaben reagieren.");
        var draft=new NativeAppSource(title,subtitle,accent,code);
        AndroidUiChecks.checkDraft("MainActivity.java",draft.java("de.adis.review"));
        return draft;
    }

    String slug() {
        String slug = Normalizer.normalize(title,Normalizer.Form.NFKD).replaceAll("\\p{M}+","")
            .replaceAll("[^A-Za-z0-9]+","-").replaceAll("^-|-$","");
        if (slug.isEmpty()) return "ADIS-App";
        return slug.substring(0,Math.min(slug.length(),40));
    }

    String packageName(String suffix) {
        return "de.adis.lokal.a"+slug().toLowerCase(Locale.ROOT).replace("-","")+suffix;
    }

    String manifest(String pkg) {
        String label = title.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
            .replace("\"","&quot;").replace("'","&apos;");
        return """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="%s"
                android:versionCode="1" android:versionName="1.0">
              <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35"/>
              <application android:allowBackup="false" android:theme="@android:style/Theme.Material.NoActionBar"
                  android:label="%s">
                <activity android:name=".MainActivity" android:exported="true" android:windowSoftInputMode="adjustResize">
                  <intent-filter>
                    <action android:name="android.intent.action.MAIN"/>
                    <category android:name="android.intent.category.LAUNCHER"/>
                  </intent-filter>
                </activity>
              </application>
            </manifest>
            """.formatted(pkg,label);
    }

    String java(String pkg) {
        return """
            package %s;
            import android.app.Activity;
            import android.content.*;
            import android.graphics.*;
            import android.graphics.drawable.*;
            import android.os.*;
            import android.view.*;
            import android.widget.*;
            import android.text.*;
            import java.util.*;
            import org.json.*;

            public class MainActivity extends Activity {
                LinearLayout root;
                SharedPreferences prefs;
                final int accent = Color.parseColor("%s");
                int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
                GradientDrawable surface(int fill, int radius, int stroke) {
                    GradientDrawable bg = new GradientDrawable();
                    bg.setColor(fill);
                    bg.setCornerRadius(dp(radius));
                    if (stroke != 0) bg.setStroke(dp(1),stroke);
                    return bg;
                }
                void place(LinearLayout parent, View view, int top) {
                    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1,-2);
                    params.topMargin = dp(top);
                    parent.addView(view,params);
                }
                LinearLayout card(LinearLayout parent) {
                    LinearLayout v = new LinearLayout(this);
                    v.setOrientation(LinearLayout.VERTICAL);
                    v.setPadding(dp(18),dp(12),dp(18),dp(18));
                    v.setBackground(surface(0xff191f2a,24,0xff303947));
                    place(parent,v,16);
                    return v;
                }
                TextView text(LinearLayout parent, String value, int sp) {
                    TextView v = new TextView(this);
                    v.setText(value);
                    v.setTextSize(sp);
                    v.setTextColor(sp >= 18 ? 0xfff5f8ff : 0xffc1cbd9);
                    v.setTypeface(Typeface.create(sp >= 18 ? "sans-serif-medium" : "sans-serif",0));
                    v.setLineSpacing(0,1.10f);
                    place(parent,v,6);
                    return v;
                }
                EditText field(LinearLayout parent, String hint) {
                    EditText v = new EditText(this);
                    v.setHint(hint);
                    v.setContentDescription(hint);
                    v.setHintTextColor(0xffa4afbf);
                    v.setTextColor(Color.WHITE);
                    v.setTextSize(17);
                    v.setMinHeight(dp(54));
                    v.setSingleLine(true);
                    v.setBackground(surface(0xff0f141d,15,0xff485566));
                    v.setPadding(dp(16),dp(12),dp(16),dp(12));
                    place(parent,v,12);
                    return v;
                }
                Button button(LinearLayout parent, String label) {
                    Button v = new Button(this);
                    v.setText(label);
                    v.setAllCaps(false);
                    v.setMinHeight(dp(52));
                    v.setTextSize(16);
                    v.setTextColor(0xff0e1520);
                    v.setPadding(dp(16),dp(10),dp(16),dp(10));
                    v.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33000000),
                        surface(accent,17,0),null));
                    place(parent,v,14);
                    return v;
                }
                private void finishControls(ViewGroup parent) {
                    for (int i=0; i<parent.getChildCount(); i++) {
                        View child=parent.getChildAt(i);
                        if (child instanceof ViewGroup) finishControls((ViewGroup)child);
                        if (!(child instanceof Button) || child instanceof CompoundButton) continue;
                        Button b=(Button)child;
                        if (b.getBackground() instanceof ColorDrawable) {
                            int fill=((ColorDrawable)b.getBackground()).getColor();
                            if (Color.alpha(fill)==255) {
                                b.setTextColor(Color.luminance(fill)>.18 ? 0xff080d14 : Color.WHITE);
                                b.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33000000),
                                    surface(fill,17,0),null));
                            }
                        }
                    }
                }
                @Override public void onCreate(Bundle state) {
                    super.onCreate(state);
                    prefs = getSharedPreferences("app",MODE_PRIVATE);
                    ScrollView scroll = new ScrollView(this);
                    scroll.setFillViewport(true);
                    scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                        new int[]{0xff111924,0xff0c1018,0xff0a0e15}));
                    scroll.setOnApplyWindowInsetsListener((v,i)->{
                        v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),
                            i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
                        return i;
                    });
                    LinearLayout page = new LinearLayout(this);
                    page.setOrientation(LinearLayout.VERTICAL);
                    page.setPadding(dp(20),dp(28),dp(20),dp(32));
                    scroll.addView(page,new ScrollView.LayoutParams(-1,-2));
                    setContentView(scroll);
                    String title = %s;
                    String subtitle = %s;
                    TextView mark = new TextView(this);
                    mark.setText(title.substring(0,title.offsetByCodePoints(0,1)).toUpperCase(Locale.ROOT));
                    mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    mark.setGravity(Gravity.CENTER);
                    mark.setTextSize(23);
                    mark.setTypeface(Typeface.DEFAULT_BOLD);
                    mark.setTextColor(accent);
                    mark.setBackground(surface((accent & 0x00ffffff) | 0x24000000,16,
                            (accent & 0x00ffffff) | 0x44000000));
                    page.addView(mark,dp(50),dp(50));
                    TextView heading=text(page,title,34);
                    heading.setPadding(0,dp(8),0,0);
                    heading.setLetterSpacing(-0.02f);
                    if (Build.VERSION.SDK_INT>=28) heading.setAccessibilityHeading(true);
                    TextView summary=text(page,subtitle,16);
                    if (subtitle.isEmpty()) summary.setVisibility(View.GONE);
                    root = new LinearLayout(this);
                    root.setOrientation(LinearLayout.VERTICAL);
                    place(page,root,12);
                    build();
                    if (root.getBackground() instanceof ColorDrawable &&
                            ((ColorDrawable)root.getBackground()).getColor()==Color.BLACK) root.setBackground(null);
                    View first=root.getChildAt(0);
                    if (first!=null && first.getClass()==TextView.class && !first.isClickable() &&
                            title.equalsIgnoreCase(((TextView)first).getText().toString().trim())) {
                        first.setVisibility(View.GONE);
                        View second=root.getChildAt(1);
                        if (second!=null && second.getClass()==TextView.class && !second.isClickable() &&
                                ((TextView)second).getText().length()>0) summary.setVisibility(View.GONE);
                    }
                    finishControls(root);
                }
                %s
            }
            """.formatted(pkg,accent,Json.write(title),Json.write(subtitle),
                (implementation.matches("(?s).*\\bchecklist\\s*\\(.*") ? CHECKLIST : "")+implementation);
    }

    private static final String CHECKLIST = """
        void checklist(LinearLayout parent,String hint,String add,String empty,String complete) {
            LinearLayout panel = card(parent);
            String key = "items:" + parent.getChildCount();
            TextView counter = text(panel,"",20);
            ProgressBar bar = new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
            bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff354254));
            place(panel,bar,8);
            EditText input = field(panel,hint);
            input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(240)});
            input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            TextView error = text(panel,empty,15);
            error.setTextColor(0xffffb6ac);
            error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            error.setVisibility(View.GONE);
            Button submit = button(panel,add);
            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            place(parent,list,4);
            ArrayList<String> entries = new ArrayList<>();
            ArrayList<Boolean> done = new ArrayList<>();
            try {
                JSONArray saved = new JSONArray(prefs.getString(key,"[]"));
                for(int i=0;i<saved.length();i++){
                    JSONArray item = saved.optJSONArray(i);
                    if(item!=null && !item.optString(0,"").trim().isEmpty()){
                        entries.add(item.optString(0));
                        done.add(item.optBoolean(1,false));
                    }
                }
            } catch(JSONException ignored) {}
            class Items {
                void showProgress() {
                    int count = Collections.frequency(done,Boolean.TRUE);
                    counter.setText(complete+"   "+count+" / "+entries.size());
                    bar.setMax(Math.max(1,entries.size()));
                    bar.setProgress(count);
                }
                void save() {
                    JSONArray data=new JSONArray();
                    for(int i=0;i<entries.size();i++) data.put(new JSONArray().put(entries.get(i)).put(done.get(i)));
                    prefs.edit().putString(key,data.toString()).apply();
                    showProgress();
                }
                void addRow(final int index) {
                    LinearLayout row=card(list);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setMinimumHeight(dp(74));
                    row.setPadding(dp(16),dp(15),dp(16),dp(15));
                    TextView check=new TextView(MainActivity.this);
                    check.setGravity(Gravity.CENTER);
                    check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    check.setTextSize(17);
                    check.setTextColor(0xff101920);
                    row.addView(check,dp(28),dp(28));
                    TextView label=new TextView(MainActivity.this);
                    label.setText(entries.get(index));
                    label.setTextSize(18);
                    label.setPaddingRelative(dp(14),0,dp(6),0);
                    row.addView(label,new LinearLayout.LayoutParams(0,-2,1));
                    TextView badge=new TextView(MainActivity.this);
                    badge.setText(complete);
                    badge.setTextColor(accent);
                    badge.setTextSize(14);
                    row.addView(badge,-2,-2);
                    Runnable render=()->{
                        boolean checked=done.get(index);
                        label.setTextColor(checked?0xffbac6d2:0xfff5f8ff);
                        label.setPaintFlags(checked ? label.getPaintFlags()|Paint.STRIKE_THRU_TEXT_FLAG :
                            label.getPaintFlags()&~Paint.STRIKE_THRU_TEXT_FLAG);
                        check.setBackground(surface(checked?accent:0xff111722,10,checked?0:0xff75869b));
                        check.setText(checked?"✓":"");
                        badge.setVisibility(checked?View.VISIBLE:View.GONE);
                        row.setContentDescription(entries.get(index)+(checked?", "+complete:""));
                    };
                    row.setFocusable(true);
                    row.setOnClickListener(v->{
                        done.set(index,!done.get(index));
                        render.run();
                        save();
                    });
                    render.run();
                }
            }
            Items items=new Items();
            for(int i=0;i<entries.size();i++) items.addRow(i);
            items.showProgress();
            submit.setOnClickListener(v->{
                String value=input.getText().toString().trim();
                if(value.isEmpty()){
                    error.setVisibility(View.VISIBLE);
                    input.requestFocus();
                    return;
                }
                error.setVisibility(View.GONE);
                entries.add(value);
                done.add(false);
                items.addRow(entries.size()-1);
                input.setText("");
                items.save();
                getSystemService(android.view.inputmethod.InputMethodManager.class)
                    .hideSoftInputFromWindow(input.getWindowToken(),0);
                input.clearFocus();
            });
            input.setOnEditorActionListener((view,action,event)->{
                if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_DONE)return false;
                submit.performClick();
                return true;
            });
        }
        """;
}
