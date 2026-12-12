// Load before the stylesheet, so a saved light preference never flashes dark.
(() => {
  const key = 'estundnzettl:theme';
  const root = document.documentElement;
  const color = document.querySelector('meta[name="theme-color"]');
  const english = root.lang === 'en';
  let button;
  function apply(light) {
    root.dataset.theme = light ? 'light' : 'dark';
    if (color) color.content = light ? '#fcf9f0' : '#081f19';
    if (!button) return;
    const label = english ? (light ? 'Dark' : 'Light') : (light ? 'Dunkel' : 'Hell');
    button.querySelector('span').textContent = label;
    button.title = english ? `Switch to ${label.toLowerCase()} mode` : `Zu „${label}“ wechseln`;
    button.setAttribute('aria-label', button.title);
    button.hidden = false;
  }
  function restore() {
    try { apply(localStorage.getItem(key) === 'light'); }
    catch { apply(root.dataset.theme === 'light'); }
  }
  restore();
  document.addEventListener('DOMContentLoaded', () => {
    button = document.querySelector('.theme-switch');
    if (!button) return;
    restore();
    button.addEventListener('click', () => {
      apply(root.dataset.theme !== 'light');
      try { localStorage.setItem(key, root.dataset.theme); }
      catch { /* The switch still works when storage is disabled. */ }
    });
  });
  window.addEventListener('pageshow', event => { if (event.persisted) restore(); });
  window.addEventListener('storage', event => { if (!event.key || event.key === key) restore(); });
})();
