import { fauxAssistantMessage, fauxProvider, fauxToolCall } from '@earendil-works/pi-ai/providers/faux';
import { chromium, type LaunchOptions } from 'playwright';

/** One pixel, as text for a request and as a file. */
export const PNG_TEXT =
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==';
export const PNG = Buffer.from(PNG_TEXT, 'base64');

/** The browser of the checks: Google Chrome, or the one that MINIAPP_BROWSER names. */
export const openBrowser = (options: LaunchOptions = {}) =>
  chromium.launch({
    ...(process.env.MINIAPP_BROWSER ? { executablePath: process.env.MINIAPP_BROWSER } : { channel: 'chrome' }),
    ...options,
  });

/** An AI service that gives prepared answers, with one model `m` that costs a little. */
export const standIn = (provider = 'one') =>
  fauxProvider({
    provider,
    models: [{ id: 'm', input: ['text', 'image'], cost: { input: 1, output: 5, cacheRead: 0.1, cacheWrite: 1 } }],
  });

/** An answer that uses several tools, or one. */
export const calls = (...list: [string, object][]) =>
  fauxAssistantMessage(
    list.map(([name, input]) => fauxToolCall(name, input as never)),
    { stopReason: 'toolUse' },
  );
export const call = (name: string, input: object = {}) => calls([name, input]);
