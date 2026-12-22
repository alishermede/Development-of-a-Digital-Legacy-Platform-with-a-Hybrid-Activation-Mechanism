/**
 * The browser Back button (and the back gesture of a phone) closes the open dialog instead of
 * leaving the page. Every open dialog owns one history entry with the same address.
 */
type Layer = { back: () => void; entry: boolean };
const layers: Layer[] = [];
/** Traversals started by a dialog that closed in another way; their events mean nothing. */
let ownTraversals = 0;

const push = (layer: Layer) => {
  history.pushState(history.state, "", location.href);
  layer.entry = true;
};
function onPopState() {
  if (ownTraversals > 0) {
    ownTraversals--;
    return;
  }
  const top = layers.at(-1);
  if (!top) return;
  top.entry = false;
  top.back();
  // The dialog stayed open, for example to ask about unsaved text: Back must work again.
  setTimeout(() => {
    if (layers.includes(top) && !top.entry) push(top);
  }, 0);
}

/** Call when a dialog opens; the result must be called when it closes. */
export function openBackLayer(back: () => void) {
  if (!layers.length) window.addEventListener("popstate", onPopState);
  const layer: Layer = { back, entry: false };
  layers.push(layer);
  push(layer);
  return () => {
    layers.splice(layers.indexOf(layer), 1);
    if (!layer.entry) return;
    ownTraversals++;
    history.back();
  };
}
export const hasBackLayer = () => layers.length > 0;
