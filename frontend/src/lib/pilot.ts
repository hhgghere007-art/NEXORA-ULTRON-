/** Pilot on the phone: PilotService.kt reads the screen and taps; this hands it the request and the AIs to ask. */
import { invoke } from '@tauri-apps/api/core';
import { errorText, pcKeys, routes } from './brain';
import { englishApps } from './commands';
import type { PhoneLink } from './phone';

/** old: Android 10 or earlier. off: not allowed yet in Android's Accessibility settings. */
export const pilotState = (): Promise<'old' | 'off' | 'ready'> =>
  invoke<{ state: 'old' | 'off' | 'ready' }>('plugin:ultronpilot|state').then((r) => r.state, () => 'old');
export const allowPilot = () => invoke('plugin:ultronpilot|allow').catch(() => undefined);

/** The clouds that may drive, in your order. Gemma is too slow for it, so it never does. */
export const pilotRoutes = (link: PhoneLink, pc = pcKeys()) =>
  routes(link, pc, [], null, false, { temperature: 0, max_tokens: 400 }, true).flatMap((r) =>
    'url' in r ? [{ url: r.url, key: r.key, body: JSON.stringify(r.body) }] : [],
  );

const when = (s: string) => {
  const m = s.match(/\b(\d{1,2})(?::(\d{2}))?\s*(am|pm)\b|\b(\d{1,2}):(\d{2})\b/i);
  if (!m) return 1e4;
  return m[3] ? ((+m[1] % 12) + (/pm/i.test(m[3]) ? 12 : 0)) * 60 + +(m[2] || 0) : +m[4] * 60 + +m[5];
};

/** Tasks and the day's plan, kept on this phone: no AI involved. */
export function planner(text: string): string | null {
  const t = text.trim().replace(/[.!?।]+$/, '');
  let tasks: string[] = [];
  try { tasks = JSON.parse(localStorage.getItem('ultron.tasks') || '[]'); } catch { /* start empty */ }
  const save = () => localStorage.setItem('ultron.tasks', JSON.stringify(tasks));
  const add = t.match(/^(?:add (?:a )?task|task add(?: koro)?|টাস্ক যোগ করো)[:\s]+(.+)$/i) ?? t.match(/^(.+?) task e add koro$/i);
  if (add) { tasks.push(add[1]); save(); return `Added task ${tasks.length}: ${add[1]}.`; }
  const done = t.match(/^(?:done|delete) task (\d+)$/i) ?? t.match(/^task (\d+) (?:done|shesh|delete koro)$/i);
  if (done) {
    const i = Number(done[1]) - 1;
    if (!tasks[i]) return 'No task with that number.';
    const [gone] = tasks.splice(i, 1); save(); return `Done: ${gone}.`;
  }
  if (!/^(?:(?:show )?my tasks|plan (?:my )?day|(?:amar )?task dekhao|(?:amar )?(?:din|day) plan koro)$/i.test(t)) return null;
  const list = tasks.map((x, i) => [x, i + 1] as const).sort((a, b) => when(a[0]) - when(b[0]));
  return list.length ? `Your day: ${list.map(([x, n]) => `${n}. ${x}`).join('; ')}.` : 'No tasks yet. Say: add task, then what to do.';
}

const RULES: [RegExp, (x: string) => string][] = [
  [/^(?:go )?back(?: koro| jao)?$|^(?:pichone|পিছনে)(?: jao| যাও)?$/i, () => 'press back'],
  [/^(?:go )?home(?: jao| e jao)?$|^হোম(?:ে যাও)?$/i, () => 'press home'],
  [/^(?:press )?enter$|^send koro$/i, () => 'press enter'],
  [/^(?:open |show )?notifications?(?: dekhao| kholo)?$/i, () => 'press notifications'],
  [/^(?:show )?recent(?:s| apps)(?: dekhao)?$/i, () => 'go recents'],
  [/^(?:open )?quick settings(?: kholo)?$/i, () => 'go quick'],
  [/^lock (?:the )?(?:phone|screen)$|^(?:phone )?lock koro$/i, () => 'go lock'],
  [/^(?:take (?:a )?)?screenshot(?: nao)?$/i, () => 'go screenshot'],
  [/^read (?:the |my )?screen$|^screen (?:poro|porho)$/i, () => 'read'],
  [/^scroll (up|down)$|^(upore|niche) (?:scroll koro|jao)$/i, (x) => `scroll ${/up/i.test(x) ? 'up' : 'down'}`],
  [/^swipe (left|right|up|down)(?: koro)?$/i, (x) => `swipe ${x.toLowerCase()}`],
  [/^like(?: koro| this| it)?$/i, () => 'click "Like"'],
  [/^(?:tap|click|press) (?:on )?(.{1,40})$|^(.{1,40}?) (?:e )?(?:tap|click|chap) (?:koro|dao)$/i, (x) => `click "${x}"`],
  [/^type (.+)$|^(.+?) (?:lekho|likho)$/i, (x) => `type "${x}"`],
  [/^search (?:for )?(.+)$|^(.+?) search koro$/i, (x) => `click "Search"\ntype "${x}"\npress enter`],
  [/^(?:open|launch) (\S+(?: \S+){0,2})$|^(\S+(?: \S+){0,2}) (?:open koro|kholo|khulo|chalu koro|খোলো|চালু করো)$/i, (x) => `open "${x}"`],
];

const LEARN: [RegExp, 'on' | 'off' | 'show' | 'forget'][] = [
  [/^(?:learning on|start learning|shekha (?:chalu|on) koro|শেখা চালু করো)$/i, 'on'],
  [/^(?:learning off|stop learning|shekha (?:bondho|off) koro|শেখা বন্ধ করো)$/i, 'off'],
  [/^(?:what (?:did|have) you learn(?:ed|t)?|ki shikh(?:echo|la|le)|কী শিখেছ|কি শিখেছ)$/i, 'show'],
  [/^(?:forget what you(?:'ve| have)? learn(?:ed|t)|shekha (?:muche dao|delete koro)|শেখা মুছে দাও)$/i, 'forget'],
];

/** Learning from reels (PilotLearn.kt): switch it, see it, wipe it. Null when it is something else. */
export async function learnCommand(said: string): Promise<string | null> {
  const t = said.trim().replace(/^(?:(?:hey|ok|okay)\s+)?(?:ultron[\s,.!]+)?/i, '').replace(/[\s.!?।]+$/, '');
  const what = LEARN.find(([re]) => re.test(t))?.[1];
  if (!what) return null;
  try {
    return (await invoke<{ said: string }>('plugin:ultronpilot|fly', { request: `learn:${what}`, routes: [] })).said;
  } catch (e) {
    return errorText(e) === 'off' ? 'First allow Ultron Pilot in Android’s Accessibility settings.' : 'I couldn’t do that.';
  }
}

/** Plain commands, chained with "then", as Pilot steps: instant and offline. Null: ask Gemma. */
export function steps(text: string): string[] | null {
  const out: string[] = [];
  for (const part of text.split(/\s*(?:,?\s*\bthen\b|\btarpor\b|তারপর)\s*/i)) {
    const t = part.trim().replace(/[.!?।]+$/, '');
    const rule = RULES.find(([re]) => re.test(t));
    if (!rule) return null;
    out.push(rule[1]((t.match(rule[0])!.slice(1).find(Boolean) ?? '').replace(/"/g, '')));
  }
  return out;
}

/** "Scroll reels", "Instagram khule reels scroll koro", "রিল বন্ধ করো": a command about reels, not a question about them. */
export const isReels = (said: string): boolean =>
  /reel|shorts|রিল|শর্টস/i.test(said) && /scroll|stop|bondho|thamo|স্ক্রল|বন্ধ|থাম/i.test(said) && !/^\s*(?:how|why|what|keno|kivabe|কেন|কিভাবে|কীভাবে)/i.test(said);

/** Everything stays on the phone: planner, routines, reels, plain steps, else Gemma. */
export async function fly(request: string, _link: PhoneLink, signal: AbortSignal): Promise<string> {
  const planned = planner(request);
  if (planned) {
    const at = planned.startsWith('Added') ? when(planned) : 1e4;
    if (at >= 1440) return planned;
    const alarm = await invoke<{ said?: string }>('plugin:ultroncommand|run', { action: 'remindat', text: planned.slice(planned.indexOf(':') + 2, -1), hour: Math.floor(at / 60), minute: at % 60 }).catch(() => null);
    return `${planned} ${alarm?.said ?? 'I couldn’t set the alarm.'}`;
  }
  let saved: Record<string, string> = {};
  try { saved = JSON.parse(localStorage.getItem('ultron.routines') || '{}'); } catch { /* none yet */ }
  const keep = request.match(/^(?:save )?routine (\S+)\s*:\s*(.+)$/i);
  if (keep) {
    localStorage.setItem('ultron.routines', JSON.stringify({ ...saved, [keep[1].toLowerCase()]: keep[2] }));
    return `Routine ${keep[1]} saved.`;
  }
  const run = request.match(/^(?:run|start) (?:routine )?(\S+?)(?: routine)?[.!]?$|^(\S+) routine (?:chalao|run koro)[.!]?$/i);
  const text = englishApps(saved[(run?.[1] ?? run?.[2] ?? '').toLowerCase()] ?? request);
  const halt = () => void invoke('plugin:ultronpilot|halt').catch(() => undefined);
  const reel = /reel|shorts|রিল|শর্টস/i.test(text);
  if (reel && /stop|bondho|thamo|বন্ধ|থাম/i.test(text)) { halt(); return 'Reels scroll stopped.'; }
  let ask = text;
  if (reel && /scroll|স্ক্রল/i.test(text)) {
    const app = /youtube|shorts/i.test(text) ? 'YouTube' : /facebook/i.test(text) ? 'Facebook' : 'Instagram';
    const sec = Number(text.match(/(\d+)\s*(?:s\b|sec|সেকেন্ড)/i)?.[1] ?? 8);
    const count = Number(text.match(/(\d+)\s*(?:ta\b|টা|reels?|shorts)/i)?.[1] ?? 100);
    ask = `reels:${app}:${Math.max(3, Math.min(sec, 120))}:${Math.min(count, 500)}`;
  } else {
    const plan = steps(text);
    if (plan) ask = `script:${plan.join('\n')}`;
  }
  signal.addEventListener('abort', halt);
  try {
    return (await invoke<{ said: string }>('plugin:ultronpilot|fly', { request: ask, routes: [] })).said;
  } catch (e) {
    return errorText(e) === 'off' ? 'Pilot is switched off in Android’s Accessibility settings.' : 'Pilot couldn’t start.';
  } finally {
    signal.removeEventListener('abort', halt);
  }
}
