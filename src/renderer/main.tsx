import { ui, deviceLanguage } from "./uiLanguage";
import React, { useEffect, useRef, useState } from "react";
import { BackendPairing } from "./BackendPairing";
import { reconnectDelay, selectChatModel } from "../shared/backendState";
import { PhoneConnectPanel } from "./PhoneConnectPanel";
import { PluginImport } from "./PluginImport";
import { WorkSteps, type WorkStep } from "./WorkSteps";
import { createRoot } from "react-dom/client";
import Markdown from "react-markdown";
import { Terminal } from "@xterm/xterm";
import { FitAddon } from "@xterm/addon-fit";
import {
  ArrowUp,
  ArrowLeft,
  Plus,
  FolderOpen,
  Folder,
  FileCode2,
  Search,
  Settings,
  ChevronRight,
  ChevronDown,
  GitBranch,
  TerminalSquare,
  PanelRight,
  PanelBottom,
  Check,
  Square,
  X,
  Minus,
  Maximize2,
  Copy,
  RefreshCw,
  Save,
  Monitor,
  Plug,
  Zap,
  Clock,
  Shield,
  Activity,
  Sun,
  Moon,
  Code2,
  Star,
  ExternalLink,
  Play,
  Download,
  LoaderCircle,
  ImagePlus,
  ShieldCheck,
  Link2,
  Phone,
} from "lucide-react";
import type {
  Preferences,
  Workspace,
  ToolResult,
  McpConfig,
} from "../shared/protocol";
import "@xterm/xterm/css/xterm.css";
import "./style.css";
import brandIcon from "../../resources/adis.png";
import { EffortPicker } from "./EffortPicker";
import { chatCommand, type SpeedMode } from "../shared/chatCommands";
import { VoiceCall } from "./VoiceCall";
import { ContextMeter } from "./ContextMeter";
import { composerMediaProfile, generationCommand } from "../shared/generatedMedia";
import { GeneratedMediaCards } from "./GeneratedMediaCards";
import { MediaSettings } from "./MediaSettings";
import { ChatPreferencesCard } from "./ChatPreferencesCard";
import { VoicePreferences } from "./VoicePreferences";
const CodeEditor = React.lazy(() =>
  import("./CodeEditor").then((m) => ({ default: m.CodeEditor })),
);

export async function api(method: string, args?: any) {
  const r = await window.adis.invoke(method, args);
  if (!r.ok) throw new Error(r.error);
  return r.value;
}
function App() {
  const [prefs, setPrefs] = useState<Preferences>();
  const [appVersion, setAppVersion] = useState("");
  const [health, setHealth] = useState<any>();
  const [configured, setConfigured] = useState(false);
  const [localBackend, setLocalBackend] = useState(false);
  const loaded = useRef(false);
  const refreshSeq = useRef(0);
  const updateContextCapacity = React.useCallback((capacity: number) => {
    setHealth((previous: any) => previous ? { ...previous, contextCapacity: capacity } : previous);
  }, []);
  const [page, setPage] = useState("chat");
  const [project, setProject] = useState<Workspace>();
  const [chats, setChats] = useState<any[]>([]);
  const [chat, setChat] = useState<any>();
  const [speedMode, setSpeedMode] = useState<SpeedMode>("normal");
  const [contextUsage, setContextUsage] = useState<any>();
  const [models, setModels] = useState<any[]>([]);
  const [model, setModel] = useState("");
  const [modelInfo, setModelInfo] = useState<any>();
  const [input, setInput] = useState("");
  const [attachments, setAttachments] = useState<
    { id: string; name: string; mime: string; size: number; preview?: string }[]
  >([]);
  const [accessMenu, setAccessMenu] = useState(false);
  const [training, setTraining] = useState<any>();
  const [trainingBusy, setTrainingBusy] = useState(false);
  const [stream, setStream] = useState("");
  const [busy, setBusy] = useState(false);
  const [generationProfile, setGenerationProfile] = useState("");
  const [generationProgress, setGenerationProgress] = useState<any>();
  const composerProfile = composerMediaProfile(input, generationProfile, busy);
  const [voiceOpen, setVoiceOpen] = useState(false);
  const voiceReply = useRef<{chat: string; resolve: (text: string) => void; reject: (error: Error) => void} | undefined>(undefined);
  const [activity, setActivity] = useState("");
  const [workSteps, setWorkSteps] = useState<WorkStep[]>([]);
  const [notice, setNotice] = useState("");
  const [approvals, setApprovals] = useState<any[]>([]);
  const [tools, setTools] = useState<any[]>([]);
  const [right, setRight] = useState(true);
  const [tab, setTab] = useState("files");
  const [entries, setEntries] = useState<any[]>([]);
  const [dir, setDir] = useState("");
  const [file, setFile] = useState<any>();
  const [edited, setEdited] = useState("");
  const [git, setGit] = useState("");
  const [diff, setDiff] = useState("");
  const [search, setSearch] = useState("");
  const [hits, setHits] = useState<any[]>([]);
  const [chatSearch, setChatSearch] = useState("");
  const [terminalShown, setTerminalShown] = useState(false);
  const [terminals, setTerminals] = useState<{ id: string; shell: string }[]>(
    [],
  );
  const [activeTerminal, setActiveTerminal] = useState("");
  const [output, setOutput] = useState<any>();
  const [doctor, setDoctor] = useState<any>();
  const [mcpDescription, setMcpDescription] = useState<any>();
  const [mcpCurrent, setMcpCurrent] = useState("");
  const [mcpName, setMcpName] = useState("");
  const [mcpTransport, setMcpTransport] = useState("stdio");
  const [mcpCommand, setMcpCommand] = useState("");
  const [mcpArgs, setMcpArgs] = useState("[]");
  const [mcpCall, setMcpCall] = useState("{}");
  const [mcpJson, setMcpJson] = useState("");
  const [mcpCandidates, setMcpCandidates] = useState<any[]>([]);
  const [mcpSearching, setMcpSearching] = useState(false);
  const [connectedMcp, setConnectedMcp] = useState<string[]>([]);
  const [mcpErrors, setMcpErrors] = useState<Record<string, string>>({});
  const [sources, setSources] = useState<any[]>([]);
  const [computer, setComputer] = useState(false);
  const [computerEdges, setComputerEdges] = useState(false);
  const [screenshot, setScreenshot] = useState("");
  const [backendUrl, setBackendUrl] = useState("https://localhost:8443");
  const [token, setToken] = useState("");
  const [pin, setPin] = useState("");
  const [memory, setMemory] = useState<any[]>([]);
  const [checkpoint, setCheckpoint] = useState<any>();
  const [textDialog, setTextDialog] = useState<{
    title: string;
    value: string;
    submit: (text: string) => void;
  }>();
  const [globalHistory, setGlobalHistory] = useState(false);
  const askText = (title: string, submit: (text: string) => void) =>
    setTextDialog({ title, value: "", submit });
  const bottom = useRef<HTMLDivElement>(null);
  const activeChat = useRef("");
  const selectionEpoch = useRef(0);
  const dirRequest = useRef(0);
  const readRequest = useRef(0);
  const terminalObjects = useRef(
    new Map<string, { term: Terminal; fit: FitAddon; dispose: () => void }>(),
  );
  const terminalBacklog = useRef(new Map<string, string[]>());
  const terminalElements = useRef(new Map<string, HTMLDivElement>());
  const safe = (fn: () => Promise<any>) => {
    void fn().catch((e) => setNotice(e.message));
  };
  const refresh = async () => {
    const sequence = ++refreshSeq.current;
    const b = await api("bootstrap");
    if (sequence !== refreshSeq.current) return;
    setConfigured(b.backendConfigured);
    setLocalBackend(b.localBackend);
    setHealth(b.health);
    loaded.current = false;
    setPrefs(b.prefs);
    const mcpStatus = await api("mcp.status");
    setConnectedMcp(
      mcpStatus
        .filter((server: any) => server.connected)
        .map((server: any) => server.id),
    );
    setMcpErrors(
      Object.fromEntries(
        mcpStatus
          .filter((server: any) => server.error)
          .map((server: any) => [server.id, server.error]),
      ),
    );
    setAppVersion(b.version);
    setBackendUrl(b.prefs.backendUrl);
    const p = b.prefs.projects.find(
      (p: Workspace) => p.id === b.prefs.activeWorkspace,
    );
    setProject(p);
    setCheckpoint(await api("checkpoint.get"));
    if (b.health?.name === "ADIS KI") await syncLists(b.health, sequence);
  };
  const syncLists = async (status: any, sequence: number) => {
    const [history, catalog] = await Promise.allSettled([
      api("chats.list"), api("models.list"),
    ]);
    if (sequence !== refreshSeq.current) return;
    if (history.status === "fulfilled") setChats(history.value);
    if (catalog.status === "fulfilled") {
      const available = catalog.value.models || [];
      setModels(available);
      setModel(current => selectChatModel(available.map((m: any) => m.name), current, status.preferredModel));
    }
    loaded.current = history.status === "fulfilled" && catalog.status === "fulfilled" &&
      catalog.value?.models?.length > 0;
  };
  useEffect(() => {
    if (!configured) return;
    let stopped = false, running = false, failures = 0;
    let timer: number;
    const probe = async () => {
      if (running || stopped) return;
      running = true;
      clearTimeout(timer);
      const sequence = refreshSeq.current;
      try {
        const status = await api("backend.health");
        if (stopped || sequence !== refreshSeq.current) return;
        if (status?.name !== "ADIS KI") throw new Error(ui("Backend nicht bereit"));
        failures = 0;
        setHealth(status);
        if (!status.ollama) loaded.current = false;
        if (!loaded.current) await syncLists(status, sequence);
      } catch {
        if (stopped || sequence !== refreshSeq.current) return;
        failures++;
        loaded.current = false;
        setHealth((previous: any) => ({ contextCapacity: previous?.contextCapacity, error: ui("Verbindung wird wiederhergestellt …") }));
      } finally {
        running = false;
        if (!stopped) timer = window.setTimeout(probe, reconnectDelay(failures));
      }
    };
    const wake = () => { if (!document.hidden) void probe(); };
    timer = window.setTimeout(probe, 3000);
    document.addEventListener("visibilitychange", wake);
    window.addEventListener("online", wake);
    return () => {
      stopped = true;
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", wake);
      window.removeEventListener("online", wake);
    };
  }, [configured]);
  const loadChats = async () => {
    setChats(await api("chats.list"));
  };
  const loadDir = async (path = "") => {
    const epoch = selectionEpoch.current;
    const request = ++dirRequest.current;
    const r: ToolResult = await api("tool.run", {
      tool: "directory.list",
      args: { path },
    });
    if (!r.ok) throw new Error(r.error);
    if (epoch !== selectionEpoch.current || request !== dirRequest.current)
      return;
    setEntries(r.result.entries);
    setDir(path);
  };
  const read = async (path: string, offset = 0) => {
    const epoch = selectionEpoch.current;
    const request = ++readRequest.current;
    const r: ToolResult = await api("tool.run", {
      tool: "file.read",
      args: { path, offset },
    });
    if (!r.ok) throw new Error(r.error);
    if (epoch !== selectionEpoch.current || request !== readRequest.current)
      return;
    setFile({ path, ...r.result });
    setEdited(r.result.content);
    setRight(true);
    setTab("files");
  };
  const openChat = async (id: string) => {
    if (busy) throw new Error(ui("Laufenden Auftrag zuerst stoppen"));
    const c = await api("chat.get", { id });
    activeChat.current = id;
    setChat(c);
    setContextUsage(c.contextUsage);
    setAttachments([]);
    setStream("");
    setPage("chat");
  };
  const selectProject = async (p: Workspace) => {
    selectionEpoch.current++;
    if (busy) throw new Error(ui("Laufenden Auftrag zuerst stoppen"));
    await api("project.select", { id: p.id });
    const selected = await api("bootstrap");
    setPrefs(selected.prefs);
    setProject(p);
    setChat(undefined);
    setContextUsage(undefined);
    setAttachments([]);
    setAccessMenu(false);
    activeChat.current = "";
    setStream("");
    setFile(undefined);
    setDir("");
    setPage("chat");
    await loadDir();
  };
  const openProject = async () => {
    const p = await api("project.open");
    if (p) {
      await selectProject(p);
      await refresh();
    }
  };
  const savePrefs = async (patch: any) =>
    setPrefs(await api("preferences.save", patch));
  const startTerminal = async (shell?: string) => {
    const r = await api("terminal.open", { shell: shell || prefs?.shell });
    if (!r.ok) throw new Error(r.error);
    setTerminals((ts) => [...ts, r.result]);
    setActiveTerminal(r.result.id);
    setTerminalShown(true);
  };
  const refreshGit = async () => {
    const [status, d] = await Promise.all([
      api("tool.run", { tool: "git.status", args: {} }),
      api("tool.run", { tool: "git.diff", args: {} }),
    ]);
    setGit(status.result?.output || status.error);
    setDiff(d.result?.output || d.error);
  };
  const send = async (content = input, voice = false): Promise<string | undefined> => {
    if ((!content.trim() && !attachments.length) || busy) return;
    const command = chatCommand(content, speedMode);
    if (command.notice) setNotice(command.status ? (health?.ollama ? ui("Backend und Modell bereit") : ui("Backendstatus prüfen")) : command.notice);
    setSpeedMode(command.mode);
    content = command.text;
    if (!content.trim()) { setInput(""); return; }
    const generation = generationCommand(content);
    if (!project && !generation) throw new Error(ui("Bitte zuerst einen Projektordner öffnen"));
    if (generation && attachments.length) throw new Error(ui("Bild- und Videobefehle verwenden derzeit eine Textbeschreibung. Angehängte Bilder zuerst entfernen."));
    let c = chat;
    if (!c) {
      c = await api("chat.create", { title: ui("Neue Aufgabe") });
      setPrefs((p) =>
        p && project
          ? {
              ...p,
              projectChats: {
                ...p.projectChats,
                [project.id]: [...(p.projectChats[project.id] || []), c.id],
              },
            }
          : p,
      );
      setChat(c);
      activeChat.current = c.id;
    }
    setBusy(true);
    setContextUsage(undefined);
    setGenerationProfile(generation?.profile || "");
    setGenerationProgress(undefined);
    const sentAttachments = attachments;
    const messageText =
      content.trim() || "Beschreibe und untersuche die angehängten Bilder.";
    setInput("");
    setAttachments([]);
    setStream("");
    setActivity(generation ? `${generation.profile} · ${ui("Auftrag wird vorbereitet …")}` : ui("Modell wird angefragt …"));
    setWorkSteps([]);
    setChat({
      ...c,
      messages: [
        ...(c.messages || []),
        { role: "user", content: messageText, attachments: sentAttachments },
      ],
    });
    let voiceFinished: Promise<string> | undefined;
    if (voice) { voiceFinished = new Promise<string>((resolve, reject) => { voiceReply.current = { chat: c.id, resolve, reject }; }); void voiceFinished.catch(() => {}); }
    try {
      await api("chat.send", {
        chat: c.id,
        content: messageText,
        voice,
        model,
        reasoning: prefs?.reasoning || "medium",
        speedMode: command.mode,
        attachments: sentAttachments.map((a) => a.id),
      });
      if (voiceFinished) return await voiceFinished;
    } catch (e) {
      if (voice) { voiceReply.current = undefined; }
      setBusy(false);
      setGenerationProfile("");
      setGenerationProgress(undefined);
      setInput((current) => current || content);
      setAttachments((current) => (current.length ? current : sentAttachments));
      throw e;
    }
  };
  useEffect(() => {
    safe(refresh);
    const unsub = window.adis.onEvent((event) => {
      if (event.type === "approval") setApprovals((a) => [...a, event]);
      if (event.type === "approvalClosed")
        setApprovals((a) => a.filter((x) => x.id !== event.id));
      if (event.type === "notice") setNotice(event.message);
      if (event.type === "tool")
        setTools((ts) => {
          const idx = ts.findIndex((t) => t.id === event.id);
          if (idx < 0) return [...ts.slice(-99), event];
          return ts.map((t) => (t.id === event.id ? { ...t, ...event } : t));
        });
      const pendingVoice = voiceReply.current;
      if (event.type === "chat" && pendingVoice && pendingVoice.chat === event.chat) {
        if (event.error) { pendingVoice.reject(new Error(event.error)); voiceReply.current = undefined; }
        else if (event.done && event.message) { pendingVoice.resolve(event.message.content || ""); voiceReply.current = undefined; }
      }
      if (event.type === "chatEnd" && pendingVoice && pendingVoice.chat === event.chat) { pendingVoice.reject(new Error(ui("Keine vollständige Sprachantwort erhalten"))); voiceReply.current = undefined; }
      if (event.type === "chat" && event.chat === activeChat.current) {
        if (event.contextUsage) setContextUsage(event.contextUsage);
        if (event.delta) setStream((t) => t + event.delta);
        if (event.activity !== undefined) setActivity(event.activity);
        if (event.workStep) setWorkSteps(previous => [
          ...previous.filter(step => step.id !== event.workStep.id).slice(-15), event.workStep,
        ]);
        if (event.generation) { setGenerationProgress(event.generation); if (event.generation.profile) setGenerationProfile(event.generation.profile); }
        if (event.error) { setNotice(event.error); setGenerationProfile(""); setGenerationProgress(undefined); }
        if (event.done) { setGenerationProfile(""); setGenerationProgress(undefined); setWorkSteps([]); }
        if (event.done && event.message)
          setChat((c: any) => ({
            ...c,
            messages: [...(c?.messages || []), event.message],
          }));
      }
      if (event.type === "chatEnd" && event.chat === activeChat.current) {
        setSpeedMode("normal");
        setBusy(false);
        setGenerationProfile("");
        setGenerationProgress(undefined);
        setActivity("");
        setStream("");
        setWorkSteps([]);
        void api("chat.get", { id: event.chat }).then(setChat);
        void loadChats();
      }
      if (event.type === "runner" && event.event === "terminal.output") {
        const ready = terminalObjects.current.get(event.terminal);
        if (ready) ready.term.write(event.text);
        else {
          const chunks = terminalBacklog.current.get(event.terminal) || [];
          chunks.push(event.text);
          if (chunks.length > 128) chunks.shift();
          terminalBacklog.current.set(event.terminal, chunks);
        }
      }
      if (event.type === "runner" && event.event === "terminal.exit")
        terminalObjects.current
          .get(event.terminal)
          ?.term.write(`\r\n[Prozess beendet · Exit ${event.exitCode}]\r\n`);
      if (event.type === "screenshot") setScreenshot(event.data);
      if (event.type === "computer") {
        setComputer(event.active);
        if (!event.active) setScreenshot("");
      }
      if (event.type === "mcp") {
        if (event.id && typeof event.connected === "boolean")
          setConnectedMcp((ids) =>
            event.connected
              ? [...new Set([...ids, event.id])]
              : ids.filter((id) => id !== event.id),
          );
        safe(refresh);
      }
    });
    return unsub;
  }, []);
  useEffect(() => {
    setComputerEdges(false);
    if (!computer) return;
    const timer = setTimeout(() => setComputerEdges(true), 4000);
    return () => clearTimeout(timer);
  }, [computer]);
  useEffect(() => {
    if (!accessMenu) return;
    const outside = (event: PointerEvent) => {
      if (
        !(event.target instanceof Element) ||
        !event.target.closest(".access-control")
      )
        setAccessMenu(false);
    };
    const escape = (event: KeyboardEvent) => {
      if (event.key === "Escape") setAccessMenu(false);
    };
    document.addEventListener("pointerdown", outside);
    document.addEventListener("keydown", escape);
    return () => {
      document.removeEventListener("pointerdown", outside);
      document.removeEventListener("keydown", escape);
    };
  }, [accessMenu]);
  useEffect(() => {
    if (!project) return;
    safe(async () => {
      await loadDir();
      setDoctor((await api("tool.run", { tool: "doctor", args: {} })).result);
    });
  }, [project?.id]);
  useEffect(() => {
    document.documentElement.dataset.theme =
      prefs?.theme === "system"
        ? matchMedia("(prefers-color-scheme: dark)").matches
          ? "dark"
          : "light"
        : prefs?.theme || "dark";
    document.documentElement.style.setProperty(
      "--accent",
      prefs?.accent || "#b7cf92",
    );
  }, [prefs?.theme, prefs?.accent]);
  useEffect(() => {
    bottom.current?.scrollIntoView({ behavior: busy ? "instant" : "smooth" });
  }, [stream, chat?.messages?.length]);
  useEffect(() => {
    if (!terminalShown) return;
    for (const t of terminals) {
      if (terminalObjects.current.has(t.id)) continue;
      const el = terminalElements.current.get(t.id);
      if (!el) continue;
      const term = new Terminal({
        fontFamily: "Cascadia Code, Consolas, monospace",
        fontSize: prefs?.fontSize || 13,
        theme: {
          background: "#131613",
          foreground: "#d8ded3",
          cursor: "#b7cf92",
        },
        cursorBlink: true,
        scrollback: 5000,
        screenReaderMode: true,
        convertEol: false,
      });
      const fit = new FitAddon();
      term.loadAddon(fit);
      term.open(el);
      const sub = term.onData((data) => {
        void api("terminal.input", { id: t.id, data });
      });
      const observer = new ResizeObserver(() => {
        try {
          fit.fit();
          void api("terminal.resize", {
            id: t.id,
            cols: term.cols,
            rows: term.rows,
          });
        } catch {
          /* hidden tab */
        }
      });
      observer.observe(el);
      terminalObjects.current.set(t.id, {
        term,
        fit,
        dispose: () => {
          sub.dispose();
          observer.disconnect();
          term.dispose();
        },
      });
      for (const chunk of terminalBacklog.current.get(t.id) || [])
        term.write(chunk);
      terminalBacklog.current.delete(t.id);
    }
    terminalObjects.current.get(activeTerminal)?.fit.fit();
  }, [terminals, activeTerminal, terminalShown]);
  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      if (e.ctrlKey && e.key === "o") {
        e.preventDefault();
        safe(openProject);
      }
      if (e.ctrlKey && e.key === "`") {
        e.preventDefault();
        setTerminalShown((v) => !v);
      }
      if (e.ctrlKey && e.key === "s" && file) {
        e.preventDefault();
        safe(async () => {
          const r = await api("editor.save", {
            path: file.path,
            content: edited,
            expectedHash: file.sha256,
          });
          if (!r.ok) throw new Error(r.error);
          await read(file.path);
        });
      }
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  }, [file, edited]);
  const resize = (
    kind: "sidebarWidth" | "inspectorWidth" | "terminalHeight",
    event: React.PointerEvent,
  ) => {
    event.preventDefault();
    const startX = event.clientX,
      startY = event.clientY;
    const initial = prefs?.[kind] || 240;
    let value = initial;
    const move = (e: PointerEvent) => {
      value =
        kind === "terminalHeight"
          ? Math.max(120, Math.min(700, initial + startY - e.clientY))
          : kind === "sidebarWidth"
            ? Math.max(180, Math.min(420, initial + e.clientX - startX))
            : Math.max(260, Math.min(800, initial + startX - e.clientX));
      setPrefs((p) => (p ? { ...p, [kind]: value } : p));
    };
    const up = () => {
      window.removeEventListener("pointermove", move);
      window.removeEventListener("pointerup", up);
      safe(() => savePrefs({ [kind]: value }));
    };
    window.addEventListener("pointermove", move);
    window.addEventListener("pointerup", up);
  };
  const newTask = () => {
    if (busy) return;
    setChat(undefined);
    setContextUsage(undefined);
    setAttachments([]);
    activeChat.current = "";
    setStream("");
    setPage("chat");
  };
  const markdown = (text: string) => (
    <Markdown
      components={{
        a: ({ href, children }) => (
          <a
            href="#"
            onClick={(e) => {
              e.preventDefault();
              if (href) safe(() => api("external.open", { url: href }));
            }}
          >
            {children}
          </a>
        ),
      }}
    >
      {text}
    </Markdown>
  );
  const isOnline = health?.ollama === true;
  const isBackendOnline = !!health && !health.error && health.name === "ADIS KI";
  const scopedChats =
    globalHistory || !project
      ? chats
      : chats.filter((c) =>
          (prefs?.projectChats[project.id] || []).includes(c.id),
        );
  return (
    <div
      className="app"
      style={
        {
          "--sidebar": `${prefs?.sidebarWidth || 252}px`,
          "--inspector": `${prefs?.inspectorWidth || 390}px`,
        } as React.CSSProperties
      }
    >
      {computer && (
        <div
          className={`computer-presence ${computerEdges ? "edges" : "dot"}`}
          aria-label={ui("Bildschirmfreigabe aktiv")}
        >
          <div className="computer-presence-dot" />
          {computerEdges && <div className="computer-presence-border" />}
        </div>
      )}
      <header className="titlebar">
        <div className="wordmark">
          <img className="brandmark" src={brandIcon} alt="ADIS" />
          <strong>ADIS</strong>
          <span>KI Desktop</span>
        </div>
        <div className="title-center">
          <span className="kbd">⌘</span> {ui("Dein eigener Coding Workspace")}
        </div>
        <div className="window-controls">
          <button
            aria-label={ui("Minimieren")}
            onClick={() => safe(() => api("window.minimize"))}
          >
            <Minus size={15} />
          </button>
          <button
            aria-label={ui("Maximieren")}
            onClick={() => safe(() => api("window.maximize"))}
          >
            <Maximize2 size={13} />
          </button>
          <button
            aria-label={ui("Schließen")}
            onClick={() => safe(() => api("window.close"))}
          >
            <X size={16} />
          </button>
        </div>
      </header>
      <aside className="sidebar">
        <div className="workspace-heading">
          <span>WORKSPACE</span>
          <button title={ui("Projekt öffnen")} onClick={() => safe(openProject)}>
            <Plus size={16} />
          </button>
        </div>
        <button className="new-task" onClick={newTask}>
          <Plus size={16} />
          {ui("Neue Aufgabe")}<span>{ui("Neu")}</span>
        </button>
        <div className="sidebar-search">
          <Search size={14} />
          <input
            aria-label={ui("Chats suchen")}
            value={chatSearch}
            onChange={(e) => setChatSearch(e.target.value)}
            placeholder={ui("Chats durchsuchen")}
          />
        </div>
        <div className="section-label">
          {ui("PROJEKTE")}
          <button onClick={() => safe(openProject)} title={ui("Projekt hinzufügen")}>
            <FolderOpen size={14} />
          </button>
        </div>
        <div className="project-list">
          {prefs?.projects.map((p) => (
            <button
              key={p.id}
              className={`project-row ${project?.id === p.id ? "selected" : ""}`}
              onClick={() => safe(() => selectProject(p))}
            >
              <Folder size={16} />
              <span>{p.name}</span>
              {p.favorite ? <Star size={12} /> : <ChevronRight size={13} />}
            </button>
          ))}
          {!prefs?.projects.length && (
            <button className="empty-project" onClick={() => safe(openProject)}>
              <FolderOpen size={17} />
              {ui("Projektordner öffnen")}
            </button>
          )}
        </div>
        <div className="section-label">
          {globalHistory ? ui("ALLE CHATS") : ui("PROJEKTAUFGABEN")}
          <button
            title={ui("Globale / Projekt-Chats")}
            onClick={() => setGlobalHistory((v) => !v)}
          >
            <Clock size={12} />
            {scopedChats.length}
          </button>
        </div>
        <div className="history">
          {scopedChats
            .filter((c) =>
              c.title?.toLowerCase().includes(chatSearch.toLowerCase()),
            )
            .slice()
            .reverse()
            .slice(0, 100)
            .map((c) => (
              <button
                key={c.id}
                className={`chat-row ${chat?.id === c.id ? "active" : ""}`}
                onClick={() => safe(() => openChat(c.id))}
              >
                <span className="chat-dot" />
                <span>{c.title}</span>
              </button>
            ))}
          {!scopedChats.length && (
            <p className="muted small sidebar-hint">
              {ui("Deine Aufgaben werden im gemeinsamen Backend gespeichert.")}
            </p>
          )}
        </div>
        <nav className="sidebar-nav">
          {[
            ["mission", "Mission Control", Activity],
            ["models", ui("Modelle"), Zap],
            ["plugins", ui("Plugins"), Plug],
            ["mcp", ui("MCP-Server"), Code2],
            ["computer", "Computer Use", Monitor],
            ["settings", ui("Einstellungen"), Settings],
          ].map(([id, label, Icon]: any) => (
            <button
              key={id}
              className={page === id ? "nav-active" : ""}
              onClick={() => {
                setPage(id);
                if (id === "models" && model)
                  safe(async () =>
                    setModelInfo(await api("models.info", { model })),
                  );
                if (id === "settings")
                  safe(async () => {
                    const [memories, status] = await Promise.allSettled([
                      api("backend.memory"),
                      api("training.get"),
                    ]);
                    if (memories.status === "fulfilled")
                      setMemory(memories.value);
                    if (status.status === "fulfilled")
                      setTraining(status.value);
                    else setNotice(status.reason.message);
                  });
              }}
            >
              <Icon size={16} />
              {label}
              {id === "computer" && computer && <span className="live-dot" />}
            </button>
          ))}
        </nav>
        <div className="profile">
          <div className="avatar">A</div>
          <div>
            <strong>{ui("Lokal. Persönlich.")}</strong>
            <span>
              <i className={isOnline ? "online" : ""} />
              {isBackendOnline ? ui("Backend verbunden") : configured ? ui("Verbinde erneut …") : ui("Backend nicht bereit")}
            </span>
          </div>
          <button
            aria-label={ui("Status aktualisieren")}
            onClick={() => safe(refresh)}
          >
            <RefreshCw size={14} />
          </button>
        </div>
      </aside>
      <div
        className="resize side"
        onPointerDown={(e) => resize("sidebarWidth", e)}
      />
      <main className="main">
        <div className="toolbar">
          <div className="breadcrumb">
            <Folder size={15} />
            <button onClick={() => safe(() => api("folder.show"))}>
              {project?.name || ui("Kein Projekt ausgewählt")}
            </button>
            <ChevronRight size={12} />
            <span>
              {page === "chat"
                ? chat?.title || ui("Neue Aufgabe")
                : (
                    {
                      mission: "Mission Control",
                      models: "Model Center",
                      plugins: "Plugin Center",
                      mcp: ui("MCP-Server"),
                      computer: "Computer Use",
                      settings: ui("Einstellungen"),
                    } as any
                  )[page]}
            </span>
          </div>
          <div className="toolbar-actions">
            <span className="local-pill">
              <span
                className={isOnline ? "online-indicator" : "offline-indicator"}
              />
              {isOnline ? ui("Lokal bereit") : isBackendOnline ? ui("Modell nicht bereit") : ui("Offline")}
            </span>
            <button
              title={ui("Terminal")}
              className={terminalShown ? "is-on" : ""}
              onClick={() => {
                if (!terminals.length && project) safe(() => startTerminal());
                else setTerminalShown((v) => !v);
              }}
            >
              <PanelBottom size={17} />
            </button>
            <button
              title={ui("Dateien und Änderungen")}
              className={right ? "is-on" : ""}
              onClick={() => setRight((v) => !v)}
            >
              <PanelRight size={17} />
            </button>
          </div>
        </div>
        <div className="work-area">
          <section className="center">
            {page === "chat" && (
              <>
                <div className="messages" data-testid="messages">
                  {!chat?.messages?.length && !busy ? (
                    <div className="welcome">
                      <div className="intro-label">
                        <span className="mini-spark">✳</span> {ui("DEIN PROJEKT. DEINE MÖGLICHKEITEN.")}
                      </div>
                      <h1>
                        {ui("Was bauen wir")}
                        <br />
                        <em>{ui("heute zusammen?")}</em>
                      </h1>
                      <p>
                        {ui("Von der ersten Idee bis zum echten Build.")}
                        <br />
                        {ui("Direkt auf deinem PC. Mit deiner lokalen KI.")}
                      </p>
                      <div className="quick-actions">
                        <button onClick={() => safe(openProject)}>
                          <FolderOpen size={19} />
                          <strong>{ui("Projekt öffnen")}</strong>
                          <span>{ui("Code erkunden und weiterbauen")}</span>
                          <ChevronRight size={15} />
                        </button>
                        <button
                          disabled={!project}
                          onClick={() =>
                            safe(() =>
                              send(
                                "Analysiere zuerst die Struktur dieses Projekts mit directory.list und file.search. Erstelle dann einen kurzen Umsetzungsplan. Ändere noch keine Dateien.",
                              ),
                            )
                          }
                        >
                          <Code2 size={19} />
                          <strong>{ui("Projekt verstehen")}</strong>
                          <span>{ui("Architektur und nächste Schritte")}</span>
                          <ChevronRight size={15} />
                        </button>
                        <button
                          disabled={!project}
                          onClick={() => safe(() => startTerminal())}
                        >
                          <TerminalSquare size={19} />
                          <strong>{ui("Terminal starten")}</strong>
                          <span>{ui("PowerShell und CMD · ConPTY")}</span>
                          <ChevronRight size={15} />
                        </button>
                      </div>
                      {checkpoint?.status === "running" && (
                        <button
                          className="resume"
                          onClick={() =>
                            safe(async () => {
                              await openChat(checkpoint.chat);
                            })
                          }
                        >
                          <Clock size={15} /> {ui("Unterbrochenen Auftrag öffnen")}
                        </button>
                      )}
                      <div className="welcome-footer">
                        <Shield size={13} />
                        {prefs?.executionMode === "full"
                          ? ui("Vollzugriff für dieses Projekt ist aktiv.")
                          : ui("Du entscheidest über den Zugriff deiner KI.")}
                      </div>
                    </div>
                  ) : (
                    <div className="conversation">
                      {chat?.messages?.map((m: any, i: number) => (
                        <article
                          key={m.id || i}
                          className={`message ${m.role}`}
                        >
                          <div className="message-header">
                            <span
                              className={
                                m.role === "user"
                                  ? "user-icon"
                                  : "assistant-icon"
                              }
                            >
                              {m.role === "user" ? "A" : "✳"}
                            </span>
                            <strong>
                              {m.role === "user" ? ui("Du") : "ADIS KI"}
                            </strong>
                            {m.model && <span>{m.model}</span>}
                          </div>
                          {m.role === "assistant" && <WorkSteps steps={m.workSteps}/>}
                          <div className="markdown">
                            {markdown(m.content || "")}
                          </div>
                          <GeneratedMediaCards message={m} save={name => api("media.save", { name })} />
                          {Array.isArray(m.attachments) &&
                            m.attachments.some((a: any) => a?.preview) && (
                              <div className="message-images">
                                {m.attachments
                                  .filter((a: any) => a?.preview)
                                  .map((a: any) => (
                                    <img
                                      key={a.id || a.name}
                                      src={a.preview}
                                      alt={a.name || ui("Angehängtes Bild")}
                                    />
                                  ))}
                              </div>
                            )}
                          {Array.isArray(m.sources) && m.sources.length > 0 && (
                            <details className="message-sources">
                              <summary>
                                <Link2 size={12} /> {ui("Quellen")}{" "}
                                <span>{m.sources.length}</span>
                              </summary>
                              <div>
                                {m.sources
                                  .filter(
                                    (s: any) =>
                                      typeof s?.url === "string" &&
                                      /^https?:\/\//i.test(s.url),
                                  )
                                  .map((s: any, index: number) => (
                                    <button
                                      key={`${s.url}-${index}`}
                                      onClick={() =>
                                        safe(() =>
                                          api("external.open", { url: s.url }),
                                        )
                                      }
                                    >
                                      <ExternalLink size={13} />
                                      <span>
                                        <strong>{s.title || s.url}</strong>
                                        <small>{s.url}</small>
                                      </span>
                                    </button>
                                  ))}
                              </div>
                            </details>
                          )}
                          {m.role === "assistant" && (
                            <div className="message-actions">
                              <button
                                onClick={() =>
                                  safe(() =>
                                    api("clipboard.write", { text: m.content }),
                                  )
                                }
                              >
                                <Copy size={12} />
                                {ui("Kopieren")}
                              </button>
                              {m.status && m.status !== "completed" && (
                                <span>{m.status}</span>
                              )}
                            </div>
                          )}
                        </article>
                      ))}
                      {busy && (
                        <article className="message assistant">
                          <div className="message-header">
                            <span className="assistant-icon animated">✳</span>
                            <strong>ADIS KI</strong>
                            <span>{generationProfile || model}</span>
                          </div>
                          <WorkSteps steps={workSteps}/>
                          {stream && (
                            <div className="markdown">{markdown(stream)}</div>
                          )}
                          <div className="activity">
                            <LoaderCircle size={13} className="spin" />
                            {activity || ui("Arbeitet …")}
                          </div>
                          {generationProgress?.totalSteps > 0 && <progress aria-label={ui("Generierungsfortschritt")} max={generationProgress.totalSteps} value={generationProgress.step || 0} />}
                          {tools
                            .filter((t) => t.status === "running")
                            .slice(-3)
                            .map((t) => (
                              <div className="inline-tool" key={t.id}>
                                <TerminalSquare size={13} />
                                {t.tool}
                                <span>{ui("läuft")}</span>
                              </div>
                            ))}
                        </article>
                      )}
                      <div ref={bottom} />
                    </div>
                  )}
                </div>
                <div className="composer-area">
                  <div className="composer">
                    {attachments.length > 0 && (
                      <div
                        className="composer-attachments"
                        aria-label={ui("Angehängte Bilder")}
                      >
                        {attachments.map((a) => (
                          <div className="attachment-preview" key={a.id}>
                            {a.preview ? (
                              <img src={a.preview} alt={a.name} />
                            ) : (
                              <ImagePlus size={22} />
                            )}
                            <span title={a.name}>{a.name}</span>
                            <button
                              aria-label={`${a.name} entfernen`}
                              onClick={() =>
                                setAttachments((items) =>
                                  items.filter((item) => item.id !== a.id),
                                )
                              }
                            >
                              <X size={12} />
                            </button>
                          </div>
                        ))}
                      </div>
                    )}
                    <textarea
                      aria-label={ui("Aufgabe beschreiben")}
                      placeholder={
                        project
                          ? ui("Beschreibe, was du bauen oder ändern möchtest …")
                          : "/Bild Beschreibung oder /video Beschreibung · Projekte über Ordner öffnen …"
                      }
                      value={input}
                      onChange={(e) => setInput(e.target.value)}
                      onKeyDown={(e) => {
                        if (e.key === "Enter" && !e.shiftKey) {
                          e.preventDefault();
                          safe(() => send());
                        }
                      }}
                    />
                    <div className="composer-bottom">
                      <div className="composer-left">
                        <button className="voice-launch" title={ui("Mit ADIS KI telefonieren")} aria-label={ui("Mit ADIS KI telefonieren")} disabled={busy || !project || !isOnline} onClick={() => setVoiceOpen(true)}><Phone size={18}/></button>
                        <button
                          title={ui("Bilder anhängen")}
                          disabled={busy}
                          onClick={() =>
                            safe(async () => {
                              const selected = await api("attachments.pick");
                              if (Array.isArray(selected))
                                setAttachments((items) =>
                                  [...items, ...selected].filter(
                                    (item, index, all) =>
                                      all.findIndex((a) => a.id === item.id) ===
                                      index,
                                  ),
                                );
                            })
                          }
                        >
                          <ImagePlus size={18} />
                        </button>
                        <select
                          aria-label={ui("Modell")}
                          value={composerProfile || model}
                          disabled={busy || !!generationCommand(input)}
                          onChange={(e) => { setGenerationProfile(""); setGenerationProgress(undefined); setModel(e.target.value); }}
                        >
                          {composerProfile && <option value={composerProfile}>{composerProfile}</option>}
                          {models.map((m) => (
                            <option key={m.name} value={m.name}>
                              {m.name}
                            </option>
                          ))}
                        </select>
                        {!composerProfile && <EffortPicker level={prefs?.reasoning || "medium"} model={model} mode={speedMode} disabled={busy} onLevel={v => safe(() => savePrefs({ reasoning: v }))} onMode={v => { setSpeedMode(v); setNotice(v === "normal" ? ui("Standard angewendet") : ui("Schnellprojektmodus angewendet · nur nächster Auftrag")); }} />}
                        <span className="agent-mode">
                          <Zap size={12} />
                          {ui("Agent")}
                        </span>
                      </div>
                      {busy ? (
                        <button
                          className="send stop"
                          title={ui("Auftrag stoppen")}
                          onClick={() => safe(() => api("agent.stop"))}
                        >
                          <Square size={14} fill="currentColor" />
                        </button>
                      ) : (
                        <button
                          className="send"
                          title={ui("Aufgabe senden")}
                          disabled={
                            (!input.trim() && !attachments.length) ||
                            (!project && !generationCommand(input)?.prompt) ||
                            !(generationCommand(input) ? isBackendOnline : isOnline)
                          }
                          onClick={() => safe(() => send())}
                        >
                          <ArrowUp size={19} />
                        </button>
                      )}
                    </div>
                  </div>
                  <div className="composer-note">
                    <ContextMeter value={contextUsage || (!busy ? chat?.contextUsage : undefined)} capacity={health?.contextCapacity} />
                    <div className="access-control">
                      <button
                        className={`access-mode ${prefs?.executionMode === "full" ? "full" : ""}`}
                        aria-haspopup="menu"
                        aria-expanded={accessMenu}
                        disabled={!project}
                        onClick={() => setAccessMenu((v) => !v)}
                      >
                        {prefs?.executionMode === "full" ? (
                          <ShieldCheck size={12} />
                        ) : (
                          <Shield size={12} />
                        )}
                        {prefs?.executionMode === "full"
                          ? ui("Vollzugriff · Projekt")
                          : ui("Ausführung nach Freigabe")}
                        <ChevronDown size={10} />
                      </button>
                      {accessMenu && (
                        <div
                          className="access-menu"
                          role="menu"
                          aria-label={ui("Ausführungszugriff")}
                        >
                          <div className="access-menu-heading">
                            {ui("Zugriff ·")} {project?.name}
                          </div>
                          {(
                            [
                              [
                                "ask",
                                ui("Nach Freigabe"),
                                ui("Dateiänderungen und Skripte einzeln bestätigen."),
                              ],
                              [
                                "full",
                                ui("Vollzugriff"),
                                ui("Skripte und Werkzeuge ohne weitere Einzelabfrage ausführen."),
                              ],
                            ] as const
                          ).map(([mode, label, description]) => (
                            <button
                              key={mode}
                              role="menuitemradio"
                              aria-checked={
                                (prefs?.executionMode || "ask") === mode
                              }
                              onClick={() => {
                                setAccessMenu(false);
                                safe(async () => {
                                  await api("access.set", { mode });
                                  await refresh();
                                });
                              }}
                            >
                              {mode === "full" ? (
                                <ShieldCheck size={17} />
                              ) : (
                                <Shield size={17} />
                              )}
                              <span>
                                <strong>{label}</strong>
                                <small>{description}</small>
                              </span>
                              {(prefs?.executionMode || "ask") === mode && (
                                <Check size={14} />
                              )}
                            </button>
                          ))}
                          <p>
                            {ui("Gilt für dieses Projekt. STOPP bleibt jederzeit verfügbar.")}
                          </p>
                        </div>
                      )}
                    </div>
                    <span>{ui("ADIS KI kann Fehler machen.")}</span>
                  </div>
                </div>
              </>
            )}
            {page === "mission" && (
              <div className="page">
                <div className="eyebrow">{ui("EIN KLARER BLICK")}</div>
                <h1>
                  Mission Control
                  <span className="heading-dot" />
                </h1>
                <p className="subtitle">
                  {ui("Echte Aktionen. Nachvollziehbare Ergebnisse.")}
                </p>
                <div className="status-grid">
                  <div>
                    <Activity />
                    <span>{ui("Auftrag")}</span>
                    <strong>{busy ? ui("Läuft") : ui("Bereit")}</strong>
                  </div>
                  <div>
                    <Code2 />
                    <span>{ui("Werkzeuge")}</span>
                    <strong>{tools.length}</strong>
                  </div>
                  <div>
                    <Shield />
                    <span>{ui("Freigaben")}</span>
                    <strong>{approvals.length}</strong>
                  </div>
                </div>
                <h3>{ui("Aktionsverlauf")}</h3>
                {!tools.length ? (
                  <div className="empty-state">
                    <Activity size={30} />
                    <p>{ui("Lokale Aktionen erscheinen hier mit echtem Status.")}</p>
                  </div>
                ) : (
                  tools
                    .slice()
                    .reverse()
                    .map((t) => (
                      <div className="timeline-row" key={t.id}>
                        <span className={`result-icon ${t.status}`}>
                          {t.status === "running" ? (
                            <LoaderCircle size={15} className="spin" />
                          ) : t.result?.ok ? (
                            <Check size={15} />
                          ) : (
                            <X size={15} />
                          )}
                        </span>
                        <div>
                          <strong>{t.tool}</strong>
                          <span>{t.status}</span>
                        </div>
                        <button onClick={() => setOutput(t)}>
                          <ExternalLink size={14} />
                        </button>
                      </div>
                    ))
                )}
              </div>
            )}
            {page === "models" && (
              <div className="page">
                <div className="eyebrow">{ui("AUF DEINEM LAPTOP")}</div>
                <h1>Model Center</h1>
                <p className="subtitle">
                  {ui("Dieselben Ollama-Modelle wie in deiner Android-App.")}
                </p>
                <div className="model-list">
                  {models.map((m) => (
                    <button
                      className={`model-card ${model === m.name ? "chosen" : ""}`}
                      key={m.name}
                      onClick={() =>
                        safe(async () => {
                          setModel(m.name);
                          if (!busy) { setGenerationProfile(""); setGenerationProgress(undefined); }
                          setModelInfo(
                            await api("models.info", { model: m.name }),
                          );
                        })
                      }
                    >
                      <div className="model-glyph">
                        <Zap size={22} />
                      </div>
                      <div>
                        <strong>{m.name}</strong>
                        <span>
                          {(m.size / 1024 ** 3).toFixed(1)} GiB ·{" "}
                          {m.details?.quantization_level || ui("lokales Modell")}
                        </span>
                      </div>
                      {model === m.name ? (
                        <Check size={18} />
                      ) : (
                        <ChevronRight size={18} />
                      )}
                    </button>
                  ))}
                </div>
                {modelInfo && (
                  <div className="card">
                    <h3>{ui("Gemeldete Fähigkeiten")}</h3>
                    <div className="tags">
                      {modelInfo.capabilities?.map((c: string) => (
                        <span key={c}>{c}</span>
                      ))}
                    </div>
                    <p className="muted small">
                      {ui("Metadaten des Providers. Die Qualität einzelner Aufgaben hängt vom Modell und Kontext ab.")}
                    </p>
                  </div>
                )}
              </div>
            )}
            {page === "settings" && (
              <div className="page">
                <div className="eyebrow">{ui("SO, WIE DU ARBEITEST")}</div>
                <h1>{ui("Einstellungen")}</h1>
                <ChatPreferencesCard key={prefs?.backendUrl} invoke={api} onCapacity={updateContextCapacity} />
                <VoicePreferences invoke={api} />
                <MediaSettings />
                <div className="card">
                  <h3>{ui("Darstellung")}</h3>
                  <div className="settings-row">
                    <div>
                      <strong>{ui("Farbschema")}</strong>
                      <span>{ui("Dein Workspace, dein Stil.")}</span>
                    </div>
                    <div className="segmented">
                      {[
                        ["dark", Moon],
                        ["light", Sun],
                        ["system", Monitor],
                      ].map(([v, Icon]: any) => (
                        <button
                          className={prefs?.theme === v ? "active" : ""}
                          key={v}
                          onClick={() => safe(() => savePrefs({ theme: v }))}
                        >
                          <Icon size={16} />
                        </button>
                      ))}
                    </div>
                  </div>
                  <div className="settings-row">
                    <label htmlFor="accent">{ui("Akzentfarbe")}</label>
                    <input
                      id="accent"
                      type="color"
                      value={prefs?.accent || "#b7cf92"}
                      onChange={(e) =>
                        safe(() => savePrefs({ accent: e.target.value }))
                      }
                    />
                  </div>
                  <div className="settings-row">
                    <label htmlFor="shell">{ui("Standardshell")}</label>
                    <select
                      id="shell"
                      value={prefs?.shell}
                      onChange={(e) =>
                        safe(() => savePrefs({ shell: e.target.value }))
                      }
                    >
                      <option value="powershell">Windows PowerShell</option>
                      <option value="cmd">CMD</option>
                      <option value="pwsh">
                        {ui("PowerShell 7 (falls installiert)")}
                      </option>
                    </select>
                  </div>
                </div>
                <PhoneConnectPanel invoke={api}/>
                <div className="card">
                  <h3>{ui("Gemeinsames Backend")}</h3>
                  <p className="muted">
                    {ui("Vorhandene lokale Zugangsdaten werden im Windows-Geheimnisspeicher geschützt. Sie gelangen nicht in den Chat.")}
                  </p>
                  <div className="connection-status">
                    <span
                      className={
                        isBackendOnline ? "online-indicator" : "offline-indicator"
                      }
                    />
                    {isBackendOnline
                      ? ui("Verbunden · ADIS KI ") + health.version
                      : health?.error || ui("Noch nicht verbunden")}
                  </div>
                  <div className="button-row">
                    {!configured && <button
                      className="outline"
                      onClick={() =>
                        safe(async () => {
                          await api("backend.import");
                          await refresh();
                        })
                      }
                    >
                      <FolderOpen size={14} />
                      {ui("Backend-Projekt auswählen")}
                    </button>}
                    {localBackend && <button
                      className="outline"
                      onClick={() => safe(() => api("backend.start"))}
                    >
                      <Play size={14} />
                      {ui("Backend starten")}
                    </button>}
                    <button className="outline" onClick={() => safe(refresh)}>
                      <RefreshCw size={14} />
                      {ui("Prüfen")}
                    </button>
                  </div>
                  {isBackendOnline && localBackend && <BackendPairing invoke={api} />}
                  {configured && <p className="muted">{ui("Verbindung geschützt · automatische Wiederverbindung aktiv")}</p>}
                  {!configured && <details>
                    <summary>{ui("Verbindung manuell einrichten")}</summary>
                    <label>
                      {ui("HTTPS-Adresse")}
                      <input
                        value={backendUrl}
                        onChange={(e) => setBackendUrl(e.target.value)}
                      />
                    </label>
                    <label>
                      {ui("Zugriffstoken")}
                      <input
                        type="password"
                        autoComplete="off"
                        value={token}
                        onChange={(e) => setToken(e.target.value)}
                      />
                    </label>
                    <label>
                      {ui("Zertifikat-Fingerabdruck")}
                      <input
                        value={pin}
                        onChange={(e) => setPin(e.target.value)}
                      />
                    </label>
                    <button
                      className="primary"
                      onClick={() =>
                        safe(async () => {
                          await api("backend.connect", {
                            url: backendUrl,
                            token,
                            pin,
                          });
                          setToken("");
                          await refresh();
                        })
                      }
                    >
                      {ui("Sicher verbinden")}
                    </button>
                  </details>}
                </div>
                {project && (
                  <div className="card">
                    <h3>{ui("Projekt ·")} {project.name}</h3>
                    <label>
                      {ui("Projektprompt")}
                      <textarea
                        value={project.prompt || ""}
                        onChange={(e) =>
                          setProject({ ...project, prompt: e.target.value })
                        }
                      />
                    </label>
                    <button
                      className="outline"
                      onClick={() =>
                        safe(async () => {
                          await api("project.update", {
                            id: project.id,
                            prompt: project.prompt || "",
                          });
                          setNotice(ui("Projektprompt gespeichert"));
                        })
                      }
                    >
                      {ui("Speichern")}
                    </button>
                    <div className="settings-row">
                      <div>
                        <strong>{ui("Agentenlauf")}</strong>
                        <span>
                          {ui("Ohne festes Schrittlimit. Mit STOPP kannst du jederzeit abbrechen.")}
                        </span>
                      </div>
                      <span className="status-pill">{ui("Fortlaufend")}</span>
                    </div>
                  </div>
                )}
                <div className="card">
                  <h3>{ui("KI & Lernen")}</h3>
                  <div className="settings-row">
                    <div className="training-copy">
                      <strong>{ui("Modell für alle verbessern")}</strong>
                      <span>
                        {ui("Freigegebene Textdialoge als lokale Trainingsbeiträge sammeln.")}
                      </span>
                    </div>
                    <button
                      className={`toggle-switch ${training?.enabled ? "on" : ""}`}
                      role="switch"
                      aria-checked={!!training?.enabled}
                      aria-label={ui("Modell für alle verbessern")}
                      disabled={trainingBusy || !training || !isOnline}
                      onClick={() =>
                        safe(async () => {
                          setTrainingBusy(true);
                          try {
                            setTraining(
                              await api("training.set", {
                                enabled: !training.enabled,
                              }),
                            );
                          } finally {
                            setTrainingBusy(false);
                          }
                        })
                      }
                    >
                      <span />
                    </button>
                  </div>
                  <p className="muted small training-explanation">
                    {!training
                      ? ui("Der Trainingsstatus wird vom gemeinsamen Backend geladen.")
                      : training.trainerConfigured
                        ? ui("Ein Trainingsdienst ist verbunden. Sein Status wird vom Backend verwaltet.")
                        : ui("Aktuell werden die Beiträge auf deinem Laptop gesammelt. Es ist noch kein Trainingsdienst verbunden; die Modellgewichte werden dadurch nicht automatisch verändert.")}
                  </p>
                  {training && (
                    <div className="training-meta">
                      <span>
                        {Number(training.samples || 0).toLocaleString(deviceLanguage)}{" "}
                        {ui("Beiträge")}
                      </span>
                      <span>{training.location || ui("Dein privater Laptop")}</span>
                    </div>
                  )}
                </div>
                <div className="card">
                  <h3>{ui("Gefundene Toolchains")}</h3>
                  <div className="toolchain-grid">
                    {doctor?.tools?.map((t: any) => (
                      <div key={t.name} title={t.path}>
                        <span
                          className={
                            t.available
                              ? "online-indicator"
                              : "offline-indicator"
                          }
                        />
                        {t.name}
                        <small>{t.available ? ui("gefunden") : ui("fehlt")}</small>
                      </div>
                    ))}
                  </div>
                </div>
                <div className="card">
                  <h3>{ui("Gemeinsames Memory")}</h3>
                  <p className="muted small">
                    {ui("Vom bestehenden Backend gespeicherte Erinnerungen.")}
                  </p>
                  {memory.map((m: any) => (
                    <p key={m.id}>{m.text}</p>
                  ))}
                  {!memory.length && (
                    <p className="muted">{ui("Keine gespeicherten Erinnerungen.")}</p>
                  )}
                </div>
              </div>
            )}
            {page === "plugins" && (
              <div className="page">
                <div className="page-heading">
                  <div>
                    <div className="eyebrow">{ui("ERWEITERE DEINEN WORKSPACE")}</div>
                    <h1>Plugin Center</h1>
                  </div>
                </div>
                <PluginImport invoke={api} onAdded={refresh}/>
                {prefs?.plugins.map((p) => (
                  <div className="plugin-card" key={p.id}>
                    <div className="plugin-glyph">
                      {p.kind === "computer-use" ? (
                        <Monitor size={24} />
                      ) : (
                        <Plug size={24} />
                      )}
                    </div>
                    <div>
                      <h3>
                        {p.name}
                        <small>{p.version}</small>
                      </h3>
                      <p>{p.description}</p>
                      <div className="tags">
                        {p.permissions.map((v) => (
                          <span key={v}>{v}</span>
                        ))}
                      </div>
                      <span className="muted small">
                        {p.publisher} · API {p.apiVersion}
                      </span>
                    </div>
                    <button
                      className={p.enabled ? "outline" : "primary"}
                      onClick={() =>
                        safe(async () => {
                          await api("plugin.toggle", {
                            id: p.id,
                            enabled: !p.enabled,
                          });
                          await refresh();
                        })
                      }
                    >
                      {p.enabled ? ui("Deaktivieren") : ui("Aktivieren")}
                    </button>
                  </div>
                ))}
              </div>
            )}
            {page === "mcp" && (
              <div className="page">
                <div className="eyebrow">{ui("VERBUNDENE WERKZEUGE")}</div>
                <h1>{ui("MCP-Server")}</h1>
                <p className="subtitle">
                  {ui("Werkzeuge verbinden. Konfiguration importieren oder lokale Integrationen finden.")}
                </p>
                <div className="card mcp-discovery">
                  <div className="page-heading">
                    <div>
                      <h3>{ui("Lokale Integrationen entdecken")}</h3>
                      <p className="muted small">
                        {ui("Sucht gezielt nach bekannten MCP-Konfigurationen und installierten Studio-Brücken.")}
                      </p>
                    </div>
                    <button
                      className="outline"
                      disabled={mcpSearching}
                      onClick={() =>
                        safe(async () => {
                          setMcpSearching(true);
                          try {
                            const found = await api("mcp.discover");
                            const candidates = Array.isArray(found)
                              ? found
                              : found?.candidates || found?.servers || [];
                            setMcpCandidates(candidates);
                            if (!candidates.length)
                              setNotice(
                                ui("Keine lokale MCP-Konfiguration gefunden. Du kannst JSON importieren."),
                              );
                          } finally {
                            setMcpSearching(false);
                          }
                        })
                      }
                    >
                      {mcpSearching ? (
                        <LoaderCircle className="spin" size={14} />
                      ) : (
                        <Search size={14} />
                      )}
                      {mcpSearching ? ui("Sucht …") : ui("Integrationen suchen")}
                    </button>
                  </div>
                  {mcpCandidates.length > 0 && (
                    <div className="mcp-candidates">
                      {mcpCandidates.map((candidate, index) => {
                        const config = candidate.config || candidate;
                        return (
                          <div key={candidate.id || config.command || index}>
                            <Plug size={17} />
                            <span>
                              <strong>
                                {candidate.name ||
                                  config.name ||
                                  ui("MCP-Integration")}
                              </strong>
                              <small>
                                {candidate.origin ||
                                  candidate.source ||
                                  config.command ||
                                  config.url}
                              </small>
                            </span>
                            <button
                              className="outline"
                              onClick={() =>
                                safe(async () => {
                                  const imported = await api("mcp.import", {
                                    json: JSON.stringify({
                                      mcpServers: {
                                        [config.name ||
                                        candidate.name ||
                                        "Lokale Integration"]: config,
                                      },
                                    }),
                                  });
                                  await refresh();
                                  setNotice(
                                    `${Array.isArray(imported) ? imported.length : 1} MCP-Konfiguration übernommen`,
                                  );
                                })
                              }
                            >
                              {ui("Übernehmen")}
                            </button>
                          </div>
                        );
                      })}
                    </div>
                  )}
                </div>
                <div className="card">
                  <h3>{ui("MCP-JSON importieren")}</h3>
                  <p className="muted small">
                    {ui("Füge eine MCP-Konfiguration mit")} <code>mcpServers</code> {ui("oder einen einzelnen Server ein. Programme werden mit dem gewählten Zugriffsmodus gestartet.")}
                  </p>
                  <label>
                    {ui("JSON-Konfiguration")}
                    <textarea
                      className="mcp-json"
                      aria-label={ui("MCP-JSON-Konfiguration")}
                      value={mcpJson}
                      onChange={(e) => setMcpJson(e.target.value)}
                      placeholder={
                        '{"mcpServers":{"mein-server":{"command":"server.exe","args":[]}}}'
                      }
                    />
                  </label>
                  <button
                    className="outline"
                    disabled={!mcpJson.trim()}
                    onClick={() =>
                      safe(async () => {
                        await api("mcp.import", { json: mcpJson });
                        setMcpJson("");
                        await refresh();
                        setNotice(ui("MCP-Konfiguration importiert"));
                      })
                    }
                  >
                    <Download size={14} /> {ui("Konfiguration importieren")}
                  </button>
                </div>
                <div className="card">
                  <h3>{ui("Server hinzufügen")}</h3>
                  <label>
                    {ui("Name")}
                    <input
                      value={mcpName}
                      onChange={(e) => setMcpName(e.target.value)}
                      placeholder={ui("Mein lokaler Server")}
                    />
                  </label>
                  <div className="two-fields">
                    <label>
                      Transport
                      <select
                        value={mcpTransport}
                        onChange={(e) => setMcpTransport(e.target.value)}
                      >
                        <option value="stdio">{ui("stdio · lokal")}</option>
                        <option value="http">Streamable HTTP</option>
                      </select>
                    </label>
                    <label>
                      {mcpTransport === "stdio" ? ui("Programm") : ui("HTTPS-Adresse")}
                      <input
                        value={mcpCommand}
                        onChange={(e) => setMcpCommand(e.target.value)}
                        placeholder={
                          mcpTransport === "stdio"
                            ? "C:\\Tools\\server.exe"
                            : "https://server.example/mcp"
                        }
                      />
                    </label>
                  </div>
                  {mcpTransport === "stdio" && (
                    <label>
                      {ui("Argumente als JSON-Array")}
                      <input
                        value={mcpArgs}
                        onChange={(e) => setMcpArgs(e.target.value)}
                      />
                    </label>
                  )}
                  <button
                    className="primary"
                    onClick={() =>
                      safe(async () => {
                        const c: McpConfig = {
                          id: crypto.randomUUID(),
                          name: mcpName,
                          transport: mcpTransport as any,
                          allowedTools: [],
                          ...(mcpTransport === "stdio"
                            ? {
                                command: mcpCommand,
                                args: JSON.parse(mcpArgs.trim() || "[]"),
                              }
                            : { url: mcpCommand }),
                        };
                        await api("mcp.save", c);
                        await refresh();
                      })
                    }
                  >
                    <Plus size={15} />
                    {ui("Server speichern")}
                  </button>
                </div>
                {prefs?.mcp.map((c) => (
                  <div className="card" key={c.id}>
                    <div className="page-heading">
                      <h3>
                        <Plug size={16} />
                        {c.name}
                        {connectedMcp.includes(c.id) && (
                          <span className="mcp-connected">
                            <Check size={11} /> {ui("Verbunden")}
                          </span>
                        )}
                      </h3>
                      <div className="button-row">
                        <button
                          className="outline"
                          onClick={() =>
                            safe(async () => {
                              setMcpDescription(
                                await api("mcp.connect", { id: c.id }),
                              );
                              setMcpCurrent(c.id);
                              setConnectedMcp((ids) => [
                                ...new Set([...ids, c.id]),
                              ]);
                            })
                          }
                        >
                          {ui("Verbinden")}
                        </button>
                        <button
                          onClick={() =>
                            safe(async () => {
                              await api("mcp.disconnect", { id: c.id });
                              setConnectedMcp((ids) =>
                                ids.filter((id) => id !== c.id),
                              );
                              if (mcpCurrent === c.id) setMcpCurrent("");
                            })
                          }
                        >
                          {ui("Trennen")}
                        </button>
                      </div>
                    </div>
                    <p className="muted small">
                      {c.transport} · {c.command || c.url}
                    </p>
                    {mcpErrors[c.id] && (
                      <p className="mcp-error">{mcpErrors[c.id]}</p>
                    )}
                    {mcpCurrent === c.id && mcpDescription && (
                      <>
                        <div className="toolchain-grid">
                          {mcpDescription.tools?.map((t: any) => (
                            <label key={t.name} className="check-row">
                              <input
                                type="checkbox"
                                checked={c.allowedTools.includes(t.name)}
                                onChange={(e) =>
                                  safe(async () => {
                                    await api("mcp.save", {
                                      ...c,
                                      allowedTools: e.target.checked
                                        ? [...c.allowedTools, t.name]
                                        : c.allowedTools.filter(
                                            (n) => n !== t.name,
                                          ),
                                    });
                                    await refresh();
                                  })
                                }
                              />
                              {t.name}
                              <button
                                disabled={!c.allowedTools.includes(t.name)}
                                title={ui("Tool aufrufen")}
                                onClick={() =>
                                  safe(async () =>
                                    setOutput(
                                      await api("mcp.call", {
                                        id: c.id,
                                        name: t.name,
                                        args: JSON.parse(mcpCall),
                                      }),
                                    ),
                                  )
                                }
                              >
                                <Play size={13} />
                              </button>
                            </label>
                          ))}
                        </div>
                        <label>
                          {ui("Tool-Argumente (JSON)")}
                          <textarea
                            value={mcpCall}
                            onChange={(e) => setMcpCall(e.target.value)}
                          />
                        </label>
                        {mcpDescription.resources?.map((r: any) => (
                          <button
                            className="outline"
                            key={r.uri}
                            onClick={() =>
                              safe(async () =>
                                setOutput(
                                  await api("mcp.resource", {
                                    id: c.id,
                                    uri: r.uri,
                                  }),
                                ),
                              )
                            }
                          >
                            {r.name}
                          </button>
                        ))}
                        {mcpDescription.prompts?.map((p: any) => (
                          <button
                            className="outline"
                            key={p.name}
                            onClick={() =>
                              safe(async () =>
                                setOutput(
                                  await api("mcp.prompt", {
                                    id: c.id,
                                    name: p.name,
                                    args: JSON.parse(mcpCall),
                                  }),
                                ),
                              )
                            }
                          >
                            {p.name}
                          </button>
                        ))}
                      </>
                    )}
                  </div>
                ))}
              </div>
            )}
            {page === "computer" && (
              <div className="page">
                <div className="eyebrow">{ui("SICHTBAR. KONTROLLIERT. LOKAL.")}</div>
                <h1>Computer Use</h1>
                <p className="subtitle">
                  {ui("Du wählst das Fenster. Jede Eingabe bleibt unter deiner Kontrolle.")}
                </p>
                {!prefs?.computerEnabled ? (
                  <div className="empty-state">
                    <Monitor size={36} />
                    <h3>{ui("Dein Desktop bleibt privat.")}</h3>
                    <p>
                      {ui("Aktiviere das Computer-Use-Plugin, um eine Sitzung freizugeben.")}
                    </p>
                    <button
                      className="primary"
                      onClick={() => setPage("plugins")}
                    >
                      {ui("Zum Plugin Center")}
                    </button>
                  </div>
                ) : (
                  <>
                    <div className="button-row">
                      <button
                        className="outline"
                        onClick={() =>
                          safe(async () =>
                            setSources(await api("computer.sources")),
                          )
                        }
                      >
                        <Monitor size={15} />
                        {ui("Fenster auswählen")}
                      </button>
                      {computer && (
                        <>
                          <button
                            className="outline"
                            onClick={() => safe(() => api("computer.capture"))}
                          >
                            <RefreshCw size={15} />
                            {ui("Aktuell beobachten")}
                          </button>
                          <button
                            className="danger"
                            onClick={() =>
                              safe(async () => {
                                await api("computer.stop");
                                setComputer(false);
                              })
                            }
                          >
                            {ui("STOPP")}
                          </button>
                        </>
                      )}
                    </div>
                    <div className="source-grid">
                      {!computer &&
                        sources.map((s) => (
                          <button
                            key={s.id}
                            onClick={() =>
                              safe(async () => {
                                await api("computer.start", { source: s.id });
                                setComputer(true);
                                await api("computer.capture");
                              })
                            }
                          >
                            <img src={s.thumbnail} />
                            <span>{s.name}</span>
                          </button>
                        ))}
                    </div>
                    {computer && (
                      <div className="screen-preview">
                        <div>
                          <span className="live-dot" />
                          {ui("Freigegebene Sitzung · Aufnahme auf Anfrage")}
                          <span>{ui("Ctrl Alt Shift X · STOPP")}</span>
                        </div>
                        {screenshot && <img src={screenshot} />}
                        <div className="button-row">
                          <button
                            className="outline"
                            onClick={() =>
                              safe(async () =>
                                setOutput(
                                  await api("tool.run", {
                                    tool: "ui.inspect",
                                    args: {},
                                  }),
                                ),
                              )
                            }
                          >
                            {ui("UI-Struktur prüfen")}
                          </button>
                        </div>
                      </div>
                    )}
                    <p className="muted small">
                      {ui("Keine automatische Aufnahme im Hintergrund. Sichere Desktops, UAC, Passwortfelder und erhöhte Anwendungen werden nicht umgangen. Das Modell sieht nur ausdrücklich angeforderte Bilder.")}
                    </p>
                  </>
                )}
              </div>
            )}
          </section>
          {right && (
            <>
              <div
                className="resize inspector"
                onPointerDown={(e) => resize("inspectorWidth", e)}
              />
              <aside className="inspector">
                <div className="inspector-tabs">
                  <button
                    className={tab === "files" ? "active" : ""}
                    onClick={() => setTab("files")}
                  >
                    <FileCode2 size={14} />
                    {ui("Dateien")}
                  </button>
                  <button
                    className={tab === "git" ? "active" : ""}
                    onClick={() => {
                      setTab("git");
                      if (project) safe(refreshGit);
                    }}
                  >
                    <GitBranch size={14} />
                    {ui("Änderungen")}
                  </button>
                  <button
                    title={ui("Aktualisieren")}
                    onClick={() =>
                      safe(() =>
                        tab === "files" ? loadDir(dir) : refreshGit(),
                      )
                    }
                  >
                    <RefreshCw size={13} />
                  </button>
                </div>
                {!project ? (
                  <div className="empty-state compact">
                    <FolderOpen size={24} />
                    <p>
                      {ui("Öffne ein Projekt,")}
                      <br />
                      {ui("um Dateien zu sehen.")}
                    </p>
                  </div>
                ) : tab === "git" ? (
                  <div className="git-pane">
                    <div className="pane-label">{ui("GIT-STATUS")}</div>
                    <pre>{git || ui("Noch nicht geprüft.")}</pre>
                    <div className="button-row">
                      <button
                        className="outline"
                        disabled={!file}
                        onClick={() =>
                          safe(async () => {
                            setOutput(
                              await api("tool.run", {
                                tool: "git.stage",
                                args: { path: file?.path || "." },
                              }),
                            );
                            await refreshGit();
                          })
                        }
                      >
                        {ui("Stagen")}
                      </button>
                      <button
                        className="outline"
                        onClick={() => {
                          askText(ui("Commit-Nachricht"), (message) =>
                            safe(async () => {
                              setOutput(
                                await api("tool.run", {
                                  tool: "git.commit",
                                  args: { message },
                                }),
                              );
                              await refreshGit();
                            }),
                          );
                        }}
                      >
                        Commit
                      </button>
                    </div>
                    <div className="pane-label">DIFF</div>
                    <pre className="diff">
                      {diff || ui("Keine ungestagten Textänderungen.")}
                    </pre>
                  </div>
                ) : (
                  <>
                    <div className="file-search">
                      <Search size={13} />
                      <input
                        aria-label={ui("Projekt durchsuchen")}
                        placeholder={ui("Dateiinhalt durchsuchen …")}
                        value={search}
                        onChange={(e) => setSearch(e.target.value)}
                        onKeyDown={(e) => {
                          if (e.key === "Enter")
                            safe(async () => {
                              const r = await api("tool.run", {
                                tool: "file.search",
                                args: { query: search },
                              });
                              if (!r.ok) throw new Error(r.error);
                              setHits(r.result.hits);
                            });
                        }}
                      />
                      {search && (
                        <button
                          onClick={() => {
                            setSearch("");
                            setHits([]);
                          }}
                        >
                          <X size={12} />
                        </button>
                      )}
                    </div>
                    {hits.length ? (
                      <div className="search-results">
                        {hits.map((h, i) => (
                          <button
                            key={i}
                            onClick={() => safe(() => read(h.path))}
                          >
                            <strong>
                              {h.path}:{h.line}
                            </strong>
                            <span>{h.text}</span>
                          </button>
                        ))}
                      </div>
                    ) : (
                      <div className="tree">
                        <div className="tree-path">
                          <button onClick={() => safe(() => loadDir(""))}>
                            {project.name}
                          </button>
                          {dir && (
                            <button
                              onClick={() =>
                                safe(() =>
                                  loadDir(
                                    dir.split(/[\\/]/).slice(0, -1).join("/"),
                                  ),
                                )
                              }
                            >
                              <ArrowLeft size={12} />
                              {ui("Zurück")}
                            </button>
                          )}
                          <button
                            title={ui("Neue Datei")}
                            onClick={() => {
                              askText(
                                ui("Relativer Dateipfad im Projekt"),
                                (filename) => {
                                  setFile({
                                    path: filename,
                                    sha256: null,
                                    content: "",
                                    size: 0,
                                    offset: 0,
                                    truncated: false,
                                  });
                                  setEdited("");
                                },
                              );
                            }}
                          >
                            <Plus size={13} />
                          </button>
                        </div>
                        {entries.map((e) => (
                          <button
                            key={e.path}
                            className={
                              file?.path === e.path ? "file-selected" : ""
                            }
                            onClick={() =>
                              safe(() =>
                                e.directory ? loadDir(e.path) : read(e.path),
                              )
                            }
                          >
                            {e.directory ? (
                              <>
                                <ChevronRight size={11} />
                                <Folder size={14} />
                              </>
                            ) : (
                              <>
                                <span className="tree-indent" />
                                <FileCode2 size={14} />
                              </>
                            )}
                            <span>{e.name}</span>
                            {!e.directory && (
                              <small>
                                {e.size < 1024
                                  ? e.size + " B"
                                  : Math.round(e.size / 1024) + " KB"}
                              </small>
                            )}
                          </button>
                        ))}
                      </div>
                    )}
                    {file && (
                      <div className="editor">
                        <div className="editor-header">
                          <FileCode2 size={13} />
                          <span>{file.path}</span>
                          {edited !== file.content && <i />}
                          <button
                            title={ui("Datei speichern")}
                            disabled={file.truncated || file.offset !== 0}
                            onClick={() =>
                              safe(async () => {
                                const r = await api("editor.save", {
                                  path: file.path,
                                  content: edited,
                                  expectedHash: file.sha256,
                                });
                                if (!r.ok) throw new Error(r.error);
                                await read(file.path);
                                await loadDir(dir);
                              })
                            }
                          >
                            <Save size={14} />
                          </button>
                          <button onClick={() => setFile(undefined)}>
                            <X size={13} />
                          </button>
                        </div>
                        <React.Suspense
                          fallback={
                            <div className="empty-state compact">
                              {ui("Editor wird geladen …")}
                            </div>
                          }
                        >
                          <CodeEditor
                            key={file.path}
                            path={file.path}
                            value={edited}
                            readOnly={file.truncated || file.offset !== 0}
                            onChange={setEdited}
                          />
                        </React.Suspense>
                        <div className="editor-footer">
                          <span>UTF-8 · {file.size} Bytes</span>
                          {file.truncated && (
                            <button
                              onClick={() =>
                                safe(() => read(file.path, file.nextOffset))
                              }
                            >
                              {ui("Nächster Abschnitt →")}
                            </button>
                          )}
                        </div>
                      </div>
                    )}
                  </>
                )}
              </aside>
            </>
          )}
        </div>
        {terminals.length > 0 && (
          <>
            <div
              className="resize terminal-resize"
              style={{ display: terminalShown ? undefined : "none" }}
              onPointerDown={(e) => resize("terminalHeight", e)}
            />
            <section
              className="terminal-panel"
              style={{
                height: prefs?.terminalHeight || 240,
                display: terminalShown ? "flex" : "none",
              }}
            >
              <div className="terminal-tabs">
                <span>
                  <TerminalSquare size={14} />
                  TERMINAL
                </span>
                {terminals.map((t) => (
                  <div
                    key={t.id}
                    data-terminal-id={t.id}
                    className={activeTerminal === t.id ? "active" : ""}
                  >
                    <button onClick={() => setActiveTerminal(t.id)}>
                      {t.shell}
                      <small>{ui("Manuell")}</small>
                    </button>
                    <button
                      title={ui("Terminal schließen")}
                      onClick={() =>
                        safe(async () => {
                          await api("terminal.close", { id: t.id });
                          terminalObjects.current.get(t.id)?.dispose();
                          terminalObjects.current.delete(t.id);
                          setTerminals((ts) => ts.filter((x) => x.id !== t.id));
                          setActiveTerminal((prev) =>
                            prev === t.id
                              ? terminals.find((x) => x.id !== t.id)?.id || ""
                              : prev,
                          );
                        })
                      }
                    >
                      <X size={12} />
                    </button>
                  </div>
                ))}
                <button
                  title={ui("PowerShell öffnen")}
                  onClick={() => safe(() => startTerminal("powershell"))}
                >
                  <Plus size={14} />
                </button>
                <button
                  title={ui("CMD öffnen")}
                  onClick={() => safe(() => startTerminal("cmd"))}
                >
                  CMD
                </button>
                <button
                  className="push"
                  onClick={() => setTerminalShown(false)}
                >
                  <ChevronDown size={16} />
                </button>
              </div>
              <div className="terminal-bodies">
                {terminals.map((t) => (
                  <div
                    key={t.id}
                    ref={(el) => {
                      if (el) terminalElements.current.set(t.id, el);
                    }}
                    className={
                      activeTerminal === t.id
                        ? "terminal-body visible"
                        : "terminal-body"
                    }
                  />
                ))}
              </div>
            </section>
          </>
        )}
        <footer className="statusbar">
          <span>
            <GitBranch size={12} />
            {project ? ui("Workspace freigegeben") : ui("Kein Workspace")}
            <i />
            {ui("Rust Runner · lokal")}
          </span>
          <span>
            {busy ? (
              <>
                <LoaderCircle size={12} className="spin" />
                {ui("Auftrag läuft")}
              </>
            ) : (
              <>
                <Check size={12} />
                {ui("Bereit")}
              </>
            )}
            <span className="version">{appVersion}</span>
          </span>
        </footer>
      </main>
      {notice && (
        <div className="toast" role="status">
          <span>{notice}</span>
          <button onClick={() => setNotice("")}>
            <X size={14} />
          </button>
        </div>
      )}
      {voiceOpen && <VoiceCall invoke={api} send={async text => (await send(text, true)) || ""} close={() => setVoiceOpen(false)} />}
      {textDialog && (
        <div className="modal-backdrop">
          <form
            className="modal"
            role="dialog"
            aria-modal="true"
            aria-label={textDialog.title}
            onSubmit={(e) => {
              e.preventDefault();
              if (textDialog.value.trim()) {
                textDialog.submit(textDialog.value.trim());
                setTextDialog(undefined);
              }
            }}
          >
            <h2>{textDialog.title}</h2>
            <label>
              {ui("Eingabe")}
              <input
                autoFocus
                value={textDialog.value}
                onChange={(e) =>
                  setTextDialog({ ...textDialog, value: e.target.value })
                }
                onKeyDown={(e) => {
                  if (e.key === "Escape") setTextDialog(undefined);
                }}
              />
            </label>
            <div className="button-row">
              <button
                type="button"
                className="outline"
                onClick={() => setTextDialog(undefined)}
              >
                {ui("Abbrechen")}
              </button>
              <button
                type="submit"
                className="primary"
                disabled={!textDialog.value.trim()}
              >
                {ui("Übernehmen")}
              </button>
            </div>
          </form>
        </div>
      )}
      {approvals[0] && (
        <div className="modal-backdrop">
          <section
            className="approval modal"
            role="dialog"
            aria-modal="true"
            aria-label={ui("Aktion freigeben")}
          >
            <div className="modal-symbol">
              <Shield size={24} />
            </div>
            <div className="eyebrow">{ui("DU ENTSCHEIDEST")}</div>
            <h2>{approvals[0].title}</h2>
            <p>
              {ui("Diese Aktion arbeitet direkt auf deinem PC. Prüfe Ziel und Inhalt vor der Ausführung.")}
            </p>
            <pre>
              {JSON.stringify(
                Object.fromEntries(
                  Object.entries(approvals[0].details || {}).filter(
                    ([key]) => !["script", "content", "text"].includes(key),
                  ),
                ),
                null,
                2,
              )}
            </pre>
            {(approvals[0].details?.script ||
              approvals[0].details?.content ||
              approvals[0].details?.text) && (
              <pre>
                {approvals[0].details.script ??
                  approvals[0].details.content ??
                  approvals[0].details.text}
              </pre>
            )}
            <div className="button-row">
              <button
                className="outline"
                autoFocus
                onClick={() =>
                  safe(() =>
                    api("approval.resolve", {
                      id: approvals[0].id,
                      allow: false,
                    }),
                  )
                }
              >
                {ui("Ablehnen")}
              </button>
              <button
                className="primary"
                onClick={() =>
                  safe(() =>
                    api("approval.resolve", {
                      id: approvals[0].id,
                      allow: true,
                    }),
                  )
                }
              >
                <Check size={16} />
                {ui("Einmal ausführen")}
              </button>
            </div>
          </section>
        </div>
      )}
      {output && (
        <div className="modal-backdrop">
          <section className="modal output" role="dialog">
            <div className="page-heading">
              <h2>{ui("Reales Ergebnis")}</h2>
              <button onClick={() => setOutput(undefined)}>
                <X size={18} />
              </button>
            </div>
            <pre>{JSON.stringify(output, null, 2)}</pre>
          </section>
        </div>
      )}
    </div>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
