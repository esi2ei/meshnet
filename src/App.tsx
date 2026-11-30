import React, { useEffect, useState } from 'react';
import { Bluetooth, ShieldCheck, Smartphone, Wifi } from 'lucide-react';
import MeshSimulator, { type LivePeer } from './components/MeshSimulator';
import PhoneWorkspace from './components/PhoneWorkspace';
import SystemInfo from './components/SystemInfo';

type ObservedRoute = { id: string; nodes: string[]; observedAt: number; observations: number };

type RuntimeSnapshot = {
  native: boolean;
  running: boolean;
  connectedPeers: LivePeer[];
  observedRoutes: ObservedRoute[];
  localNodeId: string | null;
  recentEvents: string[];
};

const emptyRuntime: RuntimeSnapshot = {
  native: false,
  running: false,
  connectedPeers: [],
  observedRoutes: [],
  localNodeId: null,
  recentEvents: [],
};

export default function App() {
  const [runtime, setRuntime] = useState(emptyRuntime);

  useEffect(() => {
    let active = true;
    const readNativeStatus = () => {
      try {
        const bridge = (window as unknown as { MeshNetNative?: { getRuntimeStatus: () => string } }).MeshNetNative;
        if (!bridge) {
          if (active) setRuntime(emptyRuntime);
          return;
        }
        const value = JSON.parse(bridge.getRuntimeStatus()) as Partial<RuntimeSnapshot>;
        if (active) setRuntime({
          native: value.native === true,
          running: value.running === true,
          connectedPeers: Array.isArray(value.connectedPeers) ? value.connectedPeers : [],
          observedRoutes: Array.isArray(value.observedRoutes) ? value.observedRoutes : [],
          localNodeId: typeof value.localNodeId === 'string' ? value.localNodeId : null,
          recentEvents: Array.isArray(value.recentEvents) ? value.recentEvents : [],
        });
      } catch {
        if (active) setRuntime(current => ({ ...current, recentEvents: [...current.recentEvents, 'Unable to read native runtime status'].slice(-30) }));
      }
    };
    readNativeStatus();
    // Keep the header status and live diagnostics current while the app is
    // foregrounded, but stop periodic bridge reads when Android backgrounds it.
    let interval: number | null = null;
    const startPolling = () => {
      if (interval === null && !document.hidden) {
        interval = window.setInterval(readNativeStatus, 1500);
      }
    };
    const stopPolling = () => {
      if (interval !== null) {
        window.clearInterval(interval);
        interval = null;
      }
    };
    readNativeStatus();
    startPolling();
    const onVisible = () => {
      if (document.hidden) stopPolling();
      else {
        readNativeStatus();
        startPolling();
      }
    };
    document.addEventListener('visibilitychange', onVisible);
    return () => {
      active = false;
      stopPolling();
      document.removeEventListener('visibilitychange', onVisible);
    };
  }, []);

  return (
    <div className="min-h-screen bg-[#0B1520] text-slate-200">
      <header className="border-b border-slate-800 bg-[#101E2D]">
        <div className="mx-auto flex max-w-[1440px] items-center justify-between gap-4 px-4 py-4 sm:px-6">
          <div className="flex items-center gap-3">
            <img src="./meshnet-mark.svg" alt="" className="h-11 w-11 shrink-0 rounded-2xl shadow-lg shadow-teal-950/30" width="44" height="44" />
            <div>
              <div className="flex flex-wrap items-center gap-2 text-lg font-bold tracking-wide text-white">MESH<span className="text-teal-400">NET</span><span className="rounded border border-cyan-500/30 bg-cyan-500/10 px-2 py-0.5 text-xs font-semibold uppercase tracking-wider text-cyan-200">Offline-first</span></div>
              <p className="mt-0.5 text-xs text-slate-400">Private-by-default · offline-first mesh</p>
            </div>
          </div>
          <div className={`hidden items-center gap-2 rounded-full border px-3 py-1.5 text-xs sm:flex ${runtime.native && runtime.running ? "border-emerald-500/25 bg-emerald-500/5 text-emerald-200" : runtime.native ? "border-slate-600 bg-slate-800/50 text-slate-200" : "border-amber-500/25 bg-amber-500/5 text-amber-200"}`}><ShieldCheck className="h-3.5 w-3.5" /> {runtime.native ? (runtime.running ? "Android · mesh active" : "Android · service stopped") : "Browser preview · no radio access"}</div>
        </div>
      </header>

      <main className="mx-auto flex w-full max-w-[1440px] flex-col gap-5 px-4 py-5 sm:px-6">
        <section aria-label="MeshNet device controls">
          <PhoneWorkspace />
        </section>
        <details className="rounded-2xl border border-slate-800 bg-[#101E2D] p-4">
          <summary className="cursor-pointer text-sm font-semibold text-slate-200">Live mesh topology and technical diagnostics</summary>
          <p className="mt-2 text-xs leading-relaxed text-slate-400">These panels are for inspecting radio connections and service events. You do not need them for everyday messaging or file sharing.</p>
          <div className="mt-4 grid gap-4 xl:grid-cols-[minmax(0,1.35fr)_minmax(320px,0.9fr)]">
            <MeshSimulator native={runtime.native} running={runtime.running} peers={runtime.connectedPeers} routes={runtime.observedRoutes} localNodeId={runtime.localNodeId} />
            <SystemInfo native={runtime.native} events={runtime.recentEvents} />
          </div>
        </details>
      </main>
    </div>
  );
}
