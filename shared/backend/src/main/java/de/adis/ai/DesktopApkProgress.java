package de.adis.ai;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Turn-local receipts only. The Windows client still resolves and authorizes every path. */
final class DesktopApkProgress {
    private final Map<String,String> writes = new HashMap<>();
    private final Set<String> failedRoots = new HashSet<>();
    private int failures;
    private boolean denied;
    private String problem = "";

    private static String key(String path) {
        return path.replace('\\','/').toLowerCase(Locale.ROOT);
    }

    private static boolean relative(String path) {
        if (path.isBlank() || path.contains(":") || path.startsWith("/")) return false;
        for (String part : path.split("/", -1))
            if (part.isBlank() || part.equals(".") || part.equals("..")) return false;
        return true;
    }

    private void written(String path, Map<String,Object> receipt) {
        String hash = Json.str(receipt, "sha256", "");
        String filename = key(path);
        if (!relative(filename) || !hash.matches("(?i)[a-f0-9]{64}")) return;
        if (!hash.equalsIgnoreCase(writes.put(filename, hash)))
            failedRoots.removeIf(root -> isBuildInput(root,filename));
    }

    // Match the three layouts staged by Desktop's Android compiler. A log,
    // README, or a repair in a different project cannot fix this build.
    private static boolean isBuildInput(String root,String file) {
        String base=root.isEmpty() ? "" : root+"/";
        if (!file.startsWith(base)) return false;
        String path=file.substring(base.length());
        for (String folder : new String[]{"","src/main/","app/src/main/"}) {
            if (path.equals(folder+"androidmanifest.xml") ||
                    path.startsWith(folder+"assets/") || path.startsWith(folder+"res/") ||
                    path.endsWith(".java") && path.startsWith(folder.isEmpty() ? "src/" : folder+"java/"))
                return true;
        }
        return false;
    }

    String revision(String path) { return writes.get(key(path)); }

    // A file name is never a build root. Correct it only if this turn actually
    // wrote both the file and its matching manifest under the same module.
    Map<String,Object> resolve(Map<String,Object> request) {
        if (!"android.localBuild".equals(request.get("action"))) return request;
        var args = Json.map(request.get("arguments"));
        String supplied = Json.str(args,"projectPath","").replace('\\','/');
        String file = key(supplied);
        if (!relative(file) || !writes.containsKey(file)) return request;
        for (int end = file.lastIndexOf('/') + 1; ; end = file.lastIndexOf('/',end-2)+1) {
            String folder = file.substring(0,end);
            if (writes.containsKey(folder+"androidmanifest.xml")) {
                String root = supplied.substring(0,end);
                if (folder.endsWith("src/main/")) {
                    if (!folder.equals("src/main/") && !folder.endsWith("/src/main/")) break;
                    root = root.substring(0,root.length()-"src/main/".length());
                }
                var fixed = new LinkedHashMap<>(args);
                if (root.isEmpty()) fixed.remove("projectPath");
                else fixed.put("projectPath",root.substring(0,root.length()-1));
                return Json.obj("action","android.localBuild","arguments",fixed);
            }
            if (end == 0) break;
        }
        return request;
    }

    private static String root(Map<String,Object> request) {
        String path = key(Json.str(Json.map(request.get("arguments")), "projectPath", ""));
        return path.equals(".") ? "" : path.replaceAll("/+$", "");
    }

    boolean blocked(Map<String,Object> request) {
        return "android.localBuild".equals(request.get("action")) && failedRoots.contains(root(request));
    }

    void observe(Map<String,Object> request, Map<String,Object> receipt) {
        String action = Json.str(request,"action","");
        if (!Set.of("file.write","file.writeBatch","android.localBuild").contains(action)) return;
        boolean ok = Json.bool(receipt,"ok",false);
        var data = DesktopIntent.payload(receipt);
        if (action.equals("file.writeBatch")) {
            for (var item : Json.list(data.get("files"))) {
                var file = Json.map(item);
                if (Json.bool(file,"ok",false) && file.get("result") instanceof Map<?,?>)
                    written(Json.str(file,"path",""), Json.map(file.get("result")));
            }
        } else if (action.equals("file.write") && ok) {
            written(Json.str(Json.map(request.get("arguments")),"path",""),data);
        }
        if (ok) return;
        String detail = DesktopIntent.failure(receipt);
        if (problem.isBlank() || !blocked(request)) problem = detail;
        if (detail.contains("Vom Nutzer abgelehnt")) denied = true;
        if (action.equals("android.localBuild")) failedRoots.add(root(request));
        failures++;
    }

    boolean stopped() { return denied || failures >= 4; }
    String problem() { return problem; }
}
