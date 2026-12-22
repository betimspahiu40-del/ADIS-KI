package de.adis.ai;

import com.sun.source.tree.*;
import com.sun.source.util.TreeScanner;
import java.io.IOException;
import java.util.*;

/** Parse-only checks for common errors in generated Android UI code. */
final class AndroidUiChecks {
    /** Parse whole generated files before a replace. This never compiles or loads user code. */
    static void checkDraft(String path,String content) {
        var compiler=javax.tools.ToolProvider.getSystemJavaCompiler();
        if(compiler==null)return; // AndroidProjects still requires a JDK before build approval.
        var source=new javax.tools.SimpleJavaFileObject(java.net.URI.create("string:///Draft.java"),
                javax.tools.JavaFileObject.Kind.SOURCE) {
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {return content;}
        };
        var errors=new javax.tools.DiagnosticCollector<javax.tools.JavaFileObject>();
        try(var manager=compiler.getStandardFileManager(null,Locale.ROOT,java.nio.charset.StandardCharsets.UTF_8)){
            var task=(com.sun.source.util.JavacTask)compiler.getTask(null,manager,errors,
                    List.of("-proc:none","-Xlint:none","-source","8"),null,List.of(source));
            var trees=new ArrayList<CompilationUnitTree>();
            task.parse().forEach(trees::add);
            var problems=errors.getDiagnostics().stream().filter(d->d.getKind()==javax.tools.Diagnostic.Kind.ERROR)
                .limit(4).map(d->path+":"+d.getLineNumber()+":"+d.getColumnNumber()+" "+d.getMessage(Locale.ROOT)).toList();
            if(!problems.isEmpty())throw new IllegalArgumentException("Java-Entwurf nicht gespeichert. "+String.join("\n",problems));
            for(var tree:trees) checkViewHierarchy(tree);
            rejectBlockingCallbacks(trees);
        } catch(IOException e) {
            throw new IllegalArgumentException("Java-Entwurf nicht gespeichert. "+e.getMessage(),e);
        }
    }

    // Track straightforward, unconditional statements only. Do not mix alternative
    // branches, loops, nested methods or different instances with the same name.
    static void checkViewHierarchy(CompilationUnitTree tree) {
        new TreeScanner<Void,Void>(){
            @Override public Void visitBlock(BlockTree block,Void unused){
                Set<String> scrolling=new HashSet<>(),filled=new HashSet<>();
                for(var statement:block.getStatements()){
                    ExpressionTree value=null;
                    String target="";
                    if(statement instanceof VariableTree variable){
                        value=variable.getInitializer();
                        target=variable.getName().toString();
                    } else if(statement instanceof ExpressionStatementTree exp){
                        value=exp.getExpression();
                        if(value instanceof AssignmentTree assign){
                            target=assign.getVariable().toString();
                            value=assign.getExpression();
                        }
                    }
                    if(!target.isEmpty()){
                        scrolling.remove(target);
                        filled.remove(target);
                        if(value instanceof NewClassTree init && Set.of("ScrollView","android.widget.ScrollView",
                                "HorizontalScrollView","android.widget.HorizontalScrollView").contains(init.getIdentifier().toString()))
                            scrolling.add(target);
                    } else if(value instanceof MethodInvocationTree call && call.getMethodSelect() instanceof MemberSelectTree select){
                        String parent=select.getExpression().toString();
                        String method=select.getIdentifier().toString();
                        if("getWindow()".equals(parent) && "setBackgroundColor".equals(method))
                            throw new IllegalArgumentException("getWindow().setBackgroundDrawable(new ColorDrawable(farbe)) verwenden. setBackgroundColor gehört zu View.");
                        if(scrolling.contains(parent)){
                            if(method.startsWith("remove"))filled.remove(parent);
                            if(method.equals("addView")&&!filled.add(parent))
                                throw new IllegalArgumentException("ScrollView "+parent+" darf nur ein direktes Kind haben. Weitere Elemente in das enthaltene Layout einfügen.");
                        }
                    } else if(value==null)filled.clear();
                }
                return super.visitBlock(block,unused);
            }
        }.scan(tree,null);
    }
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
