chrome.runtime.onMessage.addListener((m) => {
  if (m?.target !== 'offscreen') return;
  const t = document.getElementById('t');
  t.value = ''; t.focus(); document.execCommand('paste');
  if (t.value !== m.clear) { t.value = ''; return; } // inzwischen wurde etwas anderes kopiert
  t.value = ' '; t.select(); document.execCommand('copy'); t.value = '';
});
