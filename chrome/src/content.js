// Laeuft in Webseiten: erkennt Login-Felder, zeigt die Auswahl und traegt ein.
(() => {
  const ask = (op, data = {}) => chrome.runtime.sendMessage({ op, ...data }).then((r) => r?.value ?? null).catch(() => null);
  const visible = (el) => { const r = el.getBoundingClientRect(); return r.width > 20 && r.height > 8 && el.checkVisibility({ opacityProperty: true, visibilityProperty: true }) && !el.disabled && !el.readOnly; };
  const TEXT = 'input:not([type]),input[type=text],input[type=email],input[type=tel]';
  const USER = /user|login|e-?mail|benutzer|konto|account|kennung|vertrag|kunden/i;
  const NOT_USER = /search|such|q$|otp|totp|code|captcha|newsletter|coupon|phone.?code/i;
  const hint = (el) => `${el.name} ${el.id} ${el.placeholder} ${el.getAttribute('aria-label') || ''}`;

  function deep(root, sel, out = []) { // auch in offenen Shadow-Roots suchen
    out.push(...root.querySelectorAll(sel));
    for (const el of root.querySelectorAll('*')) if (el.shadowRoot) deep(el.shadowRoot, sel, out);
    return out;
  }
  const kindOf = (el) => {
    if (!(el instanceof HTMLInputElement)) return null;
    const ac = (el.autocomplete || '').toLowerCase();
    if (el.type === 'password') return /one-time|cc-/.test(ac) ? null : ac.includes('new-password') ? 'new' : 'password';
    if (!el.matches(TEXT) || /one-time|cc-/.test(ac)) return null;
    if (/username|webauthn/.test(ac)) return 'username';
    if (NOT_USER.test(hint(el))) return null;
    const pw = passwordFor(el);
    if (pw && userFor(pw) === el) return 'username';
    return (ac === 'email' || el.type === 'email' || USER.test(hint(el))) && !pw ? 'maybe' : null;
  };
  const scope = (el) => el.form || el.getRootNode();
  const inScope = (el, sel) => [...(el.form ? el.form.elements : deep(document, 'input'))].filter((x) => x.matches?.(sel) && visible(x));
  function passwordFor(el) { return inScope(el, 'input[type=password]')[0]; }
  function userFor(pw) {
    const list = inScope(pw, `${TEXT},input[type=password]`);
    const before = list.slice(0, list.indexOf(pw)).filter((x) => x.type !== 'password' && !NOT_USER.test(hint(x)));
    return before.find((x) => /username/.test(x.autocomplete)) || before.reverse().find((x) => USER.test(hint(x)) || x.type === 'email') || before[0];
  }

  // ---- Auswahl neben dem Feld ----
  let host; let frame; let anchor; let bar = false; let lastFocus;
  function close() { host?.remove(); host = frame = anchor = null; bar = false; }
  function show(url, { width, height, at }) {
    close();
    host = document.createElement('div');
    const root = host.attachShadow({ mode: 'closed' });
    frame = document.createElement('iframe');
    frame.src = url;
    frame.style.cssText = `all:initial;display:block;width:${width}px;height:${height}px;border:0;color-scheme:normal`;
    root.append(frame);
    host.popover = 'manual';
    place(at, width, height);
    document.documentElement.append(host);
    host.showPopover();
  }
  function place(at, width, height) {
    let pos = `top:12px;left:${Math.max(8, innerWidth - width - 20)}px`;
    if (at) {
      const r = at.getBoundingClientRect();
      const below = r.bottom + height + 6 < innerHeight || r.top < height + 6;
      pos = `top:${below ? r.bottom + 4 : r.top - height - 4}px;left:${Math.max(4, Math.min(r.left, innerWidth - width - 4))}px`;
    }
    host.style.cssText = `all:initial!important;position:fixed!important;margin:0!important;padding:0!important;border:0!important;background:none!important;inset:auto!important;z-index:2147483647!important;display:block!important;${pos.replace(/;/g, '!important;')}!important;width:${width}px!important;height:${height}px!important`;
  }
  async function offer(el) {
    const kind = kindOf(el); if (!kind || bar || !visible(el)) return;
    const st = await ask('status');
    if (!st?.exists) return;
    if (kind === 'maybe' && !(st.unlocked && st.count)) return;
    if (kind === 'username' && st.unlocked && !st.count) return;
    if (deepActive() !== el) return;
    const m = await ask('openMenu', { kind: kind === 'new' ? 'new' : 'login' });
    if (!m || deepActive() !== el) return;
    const rows = st.unlocked ? Math.min(m.rows, 5) + (kind === 'new' || kind === 'password' ? 1 : 0) : 1;
    show(`${chrome.runtime.getURL('menu.html')}#${encodeURIComponent(m.token)}`, { width: 320, height: 34 + Math.max(1, rows) * 48 + (st.unlocked && !m.rows ? 30 : 0), at: el });
    anchor = el; lastFocus = el;
  }
  const deepActive = () => { let a = document.activeElement; while (a?.shadowRoot?.activeElement) a = a.shadowRoot.activeElement; return a; };
  const target = (e) => e.composedPath()[0];
  document.addEventListener('focusin', (e) => offer(target(e)), true);
  document.addEventListener('mousedown', (e) => {
    const t = target(e);
    if (host && !bar && e.target !== host && t !== anchor) close();
    else if (!host && t === deepActive()) offer(t);
  }, true);
  document.addEventListener('keydown', (e) => { if (!e.isTrusted) return; if (host && !bar && (e.key === 'Escape' || e.key === 'Tab')) close(); if (e.key === 'Enter' && target(e)?.type === 'password') capture(target(e)); }, true);
  document.addEventListener('input', (e) => { if (e.isTrusted && host && !bar && target(e) === anchor) close(); }, true);
  addEventListener('scroll', () => { if (host && !bar && anchor) { const w = frame.offsetWidth; const h = frame.offsetHeight; if (visible(anchor)) place(anchor, w, h); else close(); } }, true);
  addEventListener('resize', () => { if (!bar) close(); });

  // ---- Eintragen ----
  const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
  function put(el, value) {
    if (!el || value == null) return;
    el.focus();
    setter.call(el, value);
    for (const t of ['input', 'change']) el.dispatchEvent(new Event(t, { bubbles: true, composed: true }));
  }
  async function fill(ticket) {
    const all = deep(document, 'input').filter(visible);
    const start = lastFocus?.isConnected && visible(lastFocus) ? lastFocus : null;
    const pw = start?.type === 'password' ? start : (start && passwordFor(start)) || (!start && all.find((x) => x.type === 'password' && kindOf(x)));
    const user = start && start.type !== 'password' ? start : pw ? userFor(pw) : all.find((x) => /^(username|maybe)$/.test(kindOf(x)));
    if (!pw && !user) return;
    const c = await ask('redeem', { ticket }); if (!c) return;
    if (c.generated) { // neues Passwort auch in das Wiederholungsfeld
      const targets = pw ? inScope(pw, 'input[type=password]').filter((x) => x === pw || !x.value) : [];
      targets.filter((x) => !/current-password/.test(x.autocomplete)).forEach((x) => put(x, c.password));
      return;
    }
    if (user && c.username) put(user, c.username);
    if (pw) put(pw, c.password);
    close();
  }

  // ---- Neue Logins erkennen ----
  let sent = '';
  function capture(el) {
    const list = inScope(el, 'input[type=password]').filter((x) => x.value && kindOf(x)); if (!list.length) return;
    const pw = list.findLast((x) => kindOf(x) === 'new') || (list.length > 1 ? list[list.length - 1] : list[0]);
    const username = userFor(list[0])?.value || deep(document, 'input[type=hidden][autocomplete=username],input[type=email]').find((x) => x.value)?.value || lastUser;
    const k = JSON.stringify([username, pw.value]); if (k === sent) return; sent = k;
    ask('captured', { username, password: pw.value }).then((ok) => { if (ok) setTimeout(checkPending, 1500); });
  }
  let lastUser = '';
  document.addEventListener('change', (e) => { const t = target(e); if (/^(username|maybe)$/.test(kindOf(t) || '')) lastUser = t.value; }, true);
  document.addEventListener('submit', (e) => { const p = e.target.querySelector?.('input[type=password]'); if (p) capture(p); }, true);
  document.addEventListener('click', (e) => {
    if (!e.isTrusted) return;
    const b = target(e).closest?.('button,input[type=submit],[role=button]'); if (!b || b.type === 'reset') return;
    const p = [...(b.form ? b.form.elements : deep(document, 'input'))].find((x) => x.type === 'password' && x.value); // Anzeigen-Knoepfe schaden nicht: gespeichert wird erst auf Nachfrage
    if (p && (b.type === 'submit' || !b.form) && !/anzeigen|show|auge|eye|toggle/i.test(`${b.textContent} ${b.className} ${b.getAttribute('aria-label')}`)) capture(p);
  }, true);

  async function checkPending() {
    if (window !== top) return;
    const m = await ask('pending'); if (!m) return;
    show(`${chrome.runtime.getURL('menu.html')}#${encodeURIComponent(m.token)}`, { width: 360, height: 232 }); bar = true;
  }
  chrome.runtime.onMessage.addListener((m) => {
    if (m.do === 'fill') fill(m.ticket);
    if (m.do === 'close') close();
    if (m.do === 'pending') checkPending();
  });
  checkPending();
  const a = deepActive(); if (a instanceof HTMLInputElement) offer(a);
})();
