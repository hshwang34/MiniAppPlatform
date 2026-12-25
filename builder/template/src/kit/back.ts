import { useEffect, useRef } from 'react';

// The phone's Back button closes the app unless the app has told the phone that an inner screen is open. Each open
// inner screen is one history entry, and Back takes the newest one away. The phone counts at most 8 entries, and
// none that is added within a second after a Back, so the entries here follow the open screens with that in mind.
const MOST = 8;
const AFTER_BACK_MS = 1000;
const open: { close: () => void }[] = [];
let entries = 0;
let ours = false;
let lastBack = 0;
let timer: ReturnType<typeof setTimeout> | undefined;
let listening = false;

function follow() {
  timer = undefined;
  if (ours) return; // Our own step back is on its way. It calls this again when it has arrived.
  const wanted = Math.min(open.length, MOST);
  if (entries > wanted) {
    ours = true;
    const steps = entries - wanted;
    entries = wanted;
    history.go(-steps);
  } else if (entries < wanted) {
    const wait = lastBack + AFTER_BACK_MS - Date.now();
    if (wait > 0) return void (timer = setTimeout(follow, wait));
    while (entries < wanted) history.pushState({ inner: ++entries }, '');
  }
  document.documentElement.dataset.inner = String(entries);
}
const soon = () => void (timer ??= setTimeout(follow, 0));

function onBack() {
  if (ours) {
    ours = false;
    return follow();
  }
  // The person pressed Back.
  lastBack = Date.now();
  entries = Math.max(0, entries - 1);
  document.documentElement.dataset.inner = String(entries);
  open.pop()?.close();
  soon();
}

/**
 * Tells the phone that an inner screen is open, so that Back closes it and not the app. Call it once for each screen,
 * sheet or dialog that covers the first screen: `useBack(open, () => setOpen(false))`.
 */
export function useBack(isOpen: boolean, close: () => void) {
  const latest = useRef(close);
  latest.current = close;
  useEffect(() => {
    if (!isOpen) return;
    if (!listening) {
      listening = true;
      window.addEventListener('popstate', onBack);
    }
    const screen = { close: () => latest.current() };
    open.push(screen);
    soon();
    return () => {
      const at = open.indexOf(screen);
      // Closed on the screen and not by Back, so its entry is taken away too.
      if (at >= 0) open.splice(at, 1);
      soon();
    };
  }, [isOpen]);
}
