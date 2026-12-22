/**
 * The browser Back button (and the back gesture of a phone) closes the open dialog instead of
 * leaving the page. While any dialog is open, one extra history entry with the same address exists.
 */
const layers: Array<() => void> = [];
let entry = false;
/** The entry is being removed; the browser answers with a popstate later. */
let leaving = false;

/** One step at a time, after the page has settled: a dialog may close and another open at once. */
const settle = () => void setTimeout(sync, 0);
function sync() {
  if (leaving) return;
  if (layers.length && !entry) {
    history.pushState(history.state, "", location.href);
    entry = true;
  } else if (!layers.length && entry) {
    entry = false;
    leaving = true;
    history.back();
  }
}
function onPopState() {
  if (leaving) leaving = false;
  else if (entry) {
    entry = false;
    // It may stay open, for example to ask about unsaved text: then Back must work again.
    layers.at(-1)?.();
  }
  settle();
}

/** Call when a dialog opens; the result must be called when it closes. */
export function openBackLayer(back: () => void) {
  window.addEventListener("popstate", onPopState);
  layers.push(back);
  settle();
  return () => {
    layers.splice(layers.indexOf(back), 1);
    settle();
  };
}
