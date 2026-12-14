package de.adis.ai;

import com.sun.source.tree.*;
import com.sun.source.util.TreeScanner;
import java.io.IOException;
import java.util.*;

/** Parse-only checks for common errors in generated Android UI code. */
final class AndroidUiChecks {
    private static final Set<String> CALLBACKS=Set.of("onCreate","onStart","onResume","onClick","onTouch","onTouchEvent","onDraw");
    private static final Set<String> LISTENERS=Set.of("setOnClickListener","setOnLongClickListener","setOnTouchListener","setOnCheckedChangeListener");

    static void rejectBlockingCallbacks(List<CompilationUnitTree> sources)throws IOException {
        var methods=new HashMap<String,List<MethodTree>>();
        var callbacks=new ArrayList<Tree>();
        var collect=new TreeScanner<Void,Void>(){
            @Override public Void visitMethod(MethodTree method,Void unused){
                if(method.getBody()!=null){
                    String name=method.getName().toString();
                    methods.computeIfAbsent(name,key->new ArrayList<>()).add(method);
                    if(CALLBACKS.contains(name))callbacks.add(method.getBody());
                }
                return super.visitMethod(method,unused);
            }
            @Override public Void visitMethodInvocation(MethodInvocationTree call,Void unused){
                if(LISTENERS.contains(methodName(call)))callbacks.addAll(call.getArguments());
                return super.visitMethodInvocation(call,unused);
            }
        };
        for(var source:sources)collect.scan(source,null);
        var visited=Collections.newSetFromMap(new IdentityHashMap<MethodTree,Boolean>());
        var scanner=new TreeScanner<Void,Void>(){
            @Override public Void visitMethodInvocation(MethodInvocationTree call,Void unused){
                String selection=call.getMethodSelect().toString(),name=methodName(call);
                if(selection.equals("Thread.sleep")||selection.equals("java.lang.Thread.sleep"))
                    throw new BlockingCall();
                var targets=methods.getOrDefault(name,List.of());
                // Ambiguous overloads and unknown external code are left to runtime tests.
                if(targets.size()==1&&visited.add(targets.get(0)))scan(targets.get(0).getBody(),unused);
                return super.visitMethodInvocation(call,unused);
            }
            @Override public Void visitNewClass(NewClassTree value,Void unused){
                String type=value.getIdentifier().toString();
                return type.equals("Thread")||type.equals("java.lang.Thread")?null:super.visitNewClass(value,unused);
            }
        };
        try{for(var callback:callbacks)scanner.scan(callback,null);}
        catch(BlockingCall e){throw new IOException("Android-Oberfläche blockiert: Ein UI-Callback erreicht Thread.sleep. Spielschritte mit einem zeitgesteuerten Callback ausführen, die Oberfläche pro Schritt neu zeichnen und den Ablauf beim Verlassen stoppen.");}
    }
    static void requireLayouts(List<CompilationUnitTree> sources,String appPackage,Set<String> layouts)throws IOException{
        String localResourceClass=appPackage+".R";
        var missing=new TreeSet<String>();
        for(var source:sources){
            var imports=source.getImports().stream().filter(entry->!entry.isStatic())
                    .map(entry->entry.getQualifiedIdentifier().toString()).filter(name->name.endsWith(".R")).toList();
            boolean localShortName=imports.isEmpty()?appPackage.equals(String.valueOf(source.getPackageName())):imports.contains(localResourceClass);
            new TreeScanner<Void,Void>(){
                @Override public Void visitMemberSelect(MemberSelectTree member,Void unused){
                    if(member.getExpression() instanceof MemberSelectTree group&&group.getIdentifier().contentEquals("layout")){
                        String owner=group.getExpression().toString();
                        String name=member.getIdentifier().toString();
                        if((owner.equals(localResourceClass)||localShortName&&owner.equals("R"))&&name.matches("[a-z][a-z0-9_]*")&&!layouts.contains(name))
                            missing.add("res/layout/"+name+".xml");
                    }
                    return super.visitMemberSelect(member,unused);
                }
            }.scan(source,null);
        }
        if(!missing.isEmpty())throw new IOException("In Java verwendete Android-Layouts fehlen: "+String.join(", ",missing)+". Lege die Layouts mit den im Java-Code erwarteten Views und IDs an. Noch keine APK gebaut.");
    }
    private static String methodName(MethodInvocationTree call){
        return call.getMethodSelect() instanceof MemberSelectTree member?member.getIdentifier().toString():call.getMethodSelect().toString();
    }
    private static final class BlockingCall extends RuntimeException {}
}
