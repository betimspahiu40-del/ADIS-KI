package de.adis.ai;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

final class ChatAgentTests {
    public static void main(String[] args) throws Exception {
        var updates = new java.util.ArrayList<Map<String,Object>>();
        var receipts = new java.util.ArrayList<Object>();
        try(var advisors = new ChatAgents((task, cancelled) -> "Prüfliste bereit.", new AtomicBoolean())) {
            UltraPlanning.prepare(advisors, "Lies die neue Notiz", true, new java.util.ArrayList<>(),
                    Json.obj("reasoningLevel","ultra"), false, updates::add, new AtomicBoolean(),receipts);
        }
        var start=Json.map(updates.get(0).get("workStep"));
        var last=Json.map(updates.get(updates.size()-1).get("workStep"));
        equals("requested",start.get("phase"));
        java.time.Instant.parse(Json.str(start,"started",""));
        equals("finished",last.get("phase"));
        equals(start.get("id"),last.get("id"));
        equals(1,receipts.size());
        var calls = new AtomicInteger();
        try(var agents = new ChatAgents((task, cancelled) -> {
            if(calls.getAndIncrement()==0) throw new IllegalStateException("fixture");
            return task.contains("Testfälle") ? "Testfälle geprüft." : "Plan geprüft.";
        }, new AtomicBoolean());
            var other = new ChatAgents((task, cancelled) -> "unused", new AtomicBoolean())) {
            var created = Json.map(agents.execute("spawn_agent", Json.obj("task","Prüfe die App-Architektur")));
            var id = Json.obj("agentId",created.get("agentId"));
            equals("failed", Json.map(agents.execute("wait_agent", id)).get("status"));
            agents.execute("resume_agent",id);
            equals("completed", Json.map(agents.execute("wait_agent", id)).get("status"));
            agents.execute("send_input", Json.obj("agentId",id.get("agentId"),"text","Prüfe Rotation."));
            agents.execute("send_message", Json.obj("agentId",id.get("agentId"),"text","Prüfe Offline-Start."));
            agents.execute("followup_task", Json.obj("agentId",id.get("agentId"),"task","Plane Testfälle"));
            equals("Testfälle geprüft.",Json.map(agents.execute("wait_agent", id)).get("result"));
            equals(1,Json.list(Json.map(agents.execute("list_agents",Map.of())).get("agents")).size());
            try{
                other.execute("close_agent",id);
                throw new AssertionError("Foreign worker accepted");
            }catch(IllegalArgumentException expected){}
            equals("closed",Json.map(agents.execute("close_agent",id)).get("status"));
        }
        var right=DesktopComputerTools.request("computer_right_click", Json.obj("x",14,"y",21));
        equals("mouse.click",right.get("action"));
        equals("right",Json.map(right.get("arguments")).get("button"));
        equals(2,Json.map(DesktopComputerTools.request("computer_double_click",
            Json.obj("x",14,"y",21)).get("arguments")).get("count"));
        equals("windows.list",DesktopComputerTools.request("computer_get_windows",Map.of()).get("action"));
        equals("android.localBuild",DesktopBridge.buildApkRequest(Json.obj("name","Fixture")).get("action"));
        equals(true,AndroidProjects.emptyModelCheck(Json.obj("steps",java.util.List.of())));
        equals(false,AndroidProjects.emptyModelCheck(Json.obj("steps",java.util.List.of(
            Json.obj("tapText","Hinzufügen","expectedText","Gespeichert")))));
        try {
            AndroidProjects.userUiCheck("```android-ui-check\n{\"steps\":[]}\n```");
            throw new AssertionError("Explicit empty test was accepted");
        } catch (IllegalArgumentException expected) {}
        try{
            DesktopComputerTools.request("computer_click",Json.obj("x",3,"y",5,"hwnd",123));
            throw new AssertionError("Unapproved window override was accepted");
        }catch(IllegalArgumentException expected){}
        System.out.println("PASS chat agents and mapped Computer Use actions");
    }

    private static void equals(Object expected, Object result) {
        if(!expected.equals(result)) throw new AssertionError("Expected "+expected+", got "+result);
    }
}
