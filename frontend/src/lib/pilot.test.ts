import { expect, it, vi } from 'vitest';

const native = vi.hoisted(() => ({ calls: [] as [string, unknown][], fail: false }));
vi.mock('@tauri-apps/api/core', () => ({
  Channel: class {},
  invoke: async (c: string, a: unknown) => {
    native.calls.push([c, a]);
    if (native.fail) throw { message: 'off' }; // as Android's plugins do
    return { said: 'Alarm set.' };
  },
}));

import { loadLink } from './phone';
import { fly, isReels, learnCommand, pilotRoutes } from './pilot';

const NV = `nvapi-${'a'.repeat(40)}`;
const link = { ...loadLink(), nvidia: NV, gemmaFirst: true };

it('hands the request and only cloud AIs to the phone', async () => {
  expect(pilotRoutes(link, {}).every((r) => r.url.startsWith('https://') && r.key === NV)).toBe(true);
  expect(pilotRoutes(link, {}).length).toBeGreaterThan(0);
  // A model that can find its way around a phone, not the light one that taps at random.
  expect(JSON.parse(pilotRoutes(link, {})[0].body).model).toBe('nvidia/nemotron-3.5-super-vl-120b-a12b');
  expect(await fly('set an alarm', link, new AbortController().signal)).toBe('Alarm set.');
  expect(native.calls[0]).toMatchObject(['plugin:ultronpilot|fly', { request: 'set an alarm' }]);
});

it('needs no AI key: the phone drives with its own model', async () => {
  native.calls.length = 0;
  expect(await fly('x', { ...link, nvidia: '' }, new AbortController().signal)).toBe('Alarm set.');
  expect(native.calls[0]).toMatchObject(['plugin:ultronpilot|fly', { routes: [] }]);
  native.fail = true;
  expect(await fly('x', link, new AbortController().signal)).toContain('switched off');
});

it('switches, shows and wipes learning', async () => {
  native.fail = false;
  native.calls.length = 0;
  for (const said of ['Ultron, learning on', 'শেখা বন্ধ করো।', 'ki shikhecho?', 'forget what you learned']) await learnCommand(said);
  expect(native.calls.map((c) => (c[1] as { request: string }).request)).toEqual(['learn:on', 'learn:off', 'learn:show', 'learn:forget']);
  expect(await learnCommand('open YouTube')).toBeNull();
});

it('knows a reels command from talk about reels', () => {
  for (const s of ['Instagram open kore reels scroll koro', 'open instagram and scroll reels', 'রিল বন্ধ করো']) expect(isReels(s)).toBe(true);
  for (const s of ['how do I stop watching reels', 'make a reel for me', 'open Instagram']) expect(isReels(s)).toBe(false);
});
