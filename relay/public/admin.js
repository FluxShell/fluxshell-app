/* FluxShell Relay admin UI. Vanilla JS, textContent only (no HTML injection). */
(() => {
  'use strict';
  const $ = (id) => document.getElementById(id);
  let token = '';
  let state = { tab: 'overview', overview: null, users: [], audits: [] };

  const el = (tag, props = {}, ...children) => {
    const node = document.createElement(tag);
    for (const [k, v] of Object.entries(props)) {
      if (k === 'class') node.className = v;
      else if (k === 'text') node.textContent = v;
      else if (k.startsWith('on') && typeof v === 'function') node.addEventListener(k.slice(2), v);
      else if (k === 'dataset') Object.assign(node.dataset, v);
      else if (v !== null && v !== undefined && v !== false) node.setAttribute(k, v === true ? '' : String(v));
    }
    for (const c of children.flat()) if (c !== null && c !== undefined) node.append(c instanceof Node ? c : String(c));
    return node;
  };
  const fmtBytes = (n) => { n = Number(n) || 0; const u = ['B', 'KB', 'MB', 'GB', 'TB']; let i = 0; while (n >= 1024 && i < u.length - 1) { n /= 1024; i++; } return `${n.toFixed(i ? 1 : 0)} ${u[i]}`; };
  const fmtTime = (ms) => ms ? new Date(ms).toLocaleString() : '—';
  const fmtUptime = (s) => { s = Number(s) || 0; const d = Math.floor(s / 86400), h = Math.floor(s % 86400 / 3600), m = Math.floor(s % 3600 / 60); return `${d}d ${h}h ${m}m`; };
  function toast(text, error = false) { const t = $('toast'); t.textContent = text; t.style.borderColor = error ? '#7f2d2d' : '#2c6a52'; t.hidden = false; clearTimeout(toast._t); toast._t = setTimeout(() => { t.hidden = true; }, 3500); }

  async function api(method, path, body) {
    const res = await fetch(path, { method, headers: { ...(body ? { 'Content-Type': 'application/json' } : {}), ...(token ? { Authorization: `Bearer ${token}` } : {}) }, body: body ? JSON.stringify(body) : undefined });
    let data = {}; try { data = await res.json(); } catch { /* ignore */ }
    if (!res.ok || data.ok === false) { if (res.status === 401 && token) { logout(); } const err = new Error(data.error || `http_${res.status}`); err.status = res.status; throw err; }
    return data;
  }

  function showLogin() { $('loginView').hidden = false; $('appView').hidden = true; $('who').textContent = ''; }
  function logout() { token = ''; try { sessionStorage.removeItem('fluxrelay_admin_token'); } catch { /* ignore */ } showLogin(); }
  async function enterApp(user) {
    $('loginView').hidden = true; $('appView').hidden = false;
    $('who').textContent = `${user.username} · admin`;
    await refreshAll();
  }

  async function refreshAll() { await Promise.all([loadOverview(), loadUsers(), loadInvites(), loadDevices(), loadAudit()]); }

  async function loadOverview() {
    const d = await api('GET', '/api/admin/stats');
    state.overview = d;
    $('regMode').value = d.registrationMode;
    const c = d.counts, s = d.system;
    const cards = [
      ['Uptime', fmtUptime(d.uptimeSec)], ['Online devices', d.onlineDevices], ['Users', c.users], ['Devices', c.devices],
      ['Mailbox', `${c.mailboxMessages} msg · ${fmtBytes(c.mailboxBytes)}`], ['Messages routed (since start)', d.counters.messagesRouted],
      ['Traffic routed (since start)', fmtBytes(d.counters.bytesRouted)], ['RSS memory', fmtBytes(s.rssBytes)],
      ['Load average', s.loadAvg.map(v => v.toFixed(2)).join(' / ')], ['CPU cores', s.cpus], ['DB size', fmtBytes(s.dbBytes)], ['Version', d.version],
    ];
    const box = $('statCards'); box.replaceChildren(...cards.map(([k, v]) => el('div', { class: 'stat' }, el('div', { class: 'k', text: k }), el('div', { class: 'v', text: String(v) }))));
    $('sysInfo').textContent = JSON.stringify({ process: d.process, system: d.system, counters: d.counters, mailboxTtlHours: d.mailboxTtlHours }, null, 2);
  }

  async function loadUsers() {
    const d = await api('GET', '/api/admin/users');
    state.users = d.users;
    const table = $('usersTable');
    const fields = [['maxDevices', 'Devices', 100], ['maxConnections', 'Connections', 200], ['maxMailboxBytes', 'Mailbox bytes', 1073741824], ['maxStoredMessages', 'Stored msgs', 100000], ['dailyTrafficBytes', 'Daily traffic', 1099511627776], ['msgRatePerSec', 'Msg/sec', 10000]];
    const head = el('tr', {}, el('th', { text: 'User' }), el('th', { text: 'Role / status' }), ...fields.map(f => el('th', { text: f[1] })), el('th', { text: 'Devices (used)' }), el('th', { text: 'Actions' }));
    const rows = d.users.map(u => {
      const inputs = {};
      const cells = fields.map(([key, , max]) => {
        const inp = el('input', { type: 'number', min: 1, max, placeholder: String(d.defaults[key]), value: u.limits[key] ?? '' });
        inputs[key] = inp; return el('td', {}, inp);
      });
      const roleSel = el('select', {}, el('option', { value: 'user', text: 'user' }), el('option', { value: 'admin', text: 'admin' }));
      roleSel.value = u.role;
      const pw = el('input', { type: 'password', placeholder: 'new password (optional)', autocomplete: 'new-password', style: 'width:130px' });
      return el('tr', {},
        el('td', {}, el('strong', { text: u.username }), el('div', { class: 'muted', text: `created ${fmtTime(u.createdAt)}` }), u.mfaEnabled ? el('span', { class: 'badge', text: 'MFA' }) : el('span', { class: 'badge warn', text: 'no MFA' })),
        el('td', {}, roleSel, el('div', { style: 'margin-top:6px' }, el('span', { class: `badge ${u.disabled ? 'off' : ''}`, text: u.disabled ? 'disabled' : 'active' }))),
        ...cells,
        el('td', { text: `${u.devices} · ${u.onlineConnections} online` }),
        el('td', { class: 'actions' },
          el('button', { class: 'small primary', text: 'Save', onclick: async () => {
            const limits = {}; for (const [key] of fields) limits[key] = inputs[key].value === '' ? null : Number(inputs[key].value);
            const body = { role: roleSel.value, limits };
            if (pw.value) body.password = pw.value;
            try { await api('PATCH', `/api/admin/users/${u.id}`, body); pw.value = ''; toast(`Saved ${u.username}`); await Promise.all([loadUsers(), loadOverview()]); } catch (e) { toast(`Save failed: ${e.message}`, true); }
          } }),
          el('button', { class: 'small', text: u.disabled ? 'Enable' : 'Disable', onclick: async () => {
            try { await api('PATCH', `/api/admin/users/${u.id}`, { disabled: !u.disabled }); toast(`${u.username}: ${u.disabled ? 'enabled' : 'disabled'}`); await Promise.all([loadUsers(), loadOverview()]); } catch (e) { toast(e.message, true); }
          } }),
          el('button', { class: 'small danger', text: 'Delete', onclick: async () => {
            if (!confirm(`Delete user ${u.username} and all relay data?`)) return;
            try { await api('DELETE', `/api/admin/users/${u.id}`); toast('Deleted'); await refreshAll(); } catch (e) { toast(e.message, true); }
          } })));
    });
    table.replaceChildren(el('thead', {}, head), el('tbody', {}, rows));
  }

  async function loadInvites() {
    const d = await api('GET', '/api/admin/invites');
    const table = $('invitesTable');
    const head = el('tr', {}, el('th', { text: 'Code' }), el('th', { text: 'Uses' }), el('th', { text: 'Expires' }), el('th', { text: 'Status' }), el('th', { text: 'Actions' }));
    const rows = d.invites.map(i => {
      const expired = i.expires_at <= Date.now(), exhausted = i.uses >= i.max_uses, status = i.disabled ? 'revoked' : expired ? 'expired' : exhausted ? 'used' : 'active';
      return el('tr', {}, el('td', {}, el('code', { text: i.code })), el('td', { text: `${i.uses} / ${i.max_uses}` }), el('td', { text: fmtTime(i.expires_at) }), el('td', {}, el('span', { class: `badge ${status === 'active' ? '' : 'off'}`, text: status })),
        el('td', {}, el('button', { class: 'small danger', text: 'Revoke', disabled: status !== 'active', onclick: async () => { try { await api('DELETE', `/api/admin/invites/${i.code}`); toast('Revoked'); await loadInvites(); } catch (e) { toast(e.message, true); } } })));
    });
    table.replaceChildren(el('thead', {}, head), el('tbody', {}, rows));
  }

  async function loadDevices() {
    const d = await api('GET', '/api/admin/devices');
    const table = $('devicesTable');
    const head = el('tr', {}, el('th', { text: 'Device' }), el('th', { text: 'User' }), el('th', { text: 'Platform' }), el('th', { text: 'Last seen' }), el('th', { text: 'Status' }), el('th', { text: 'Actions' }));
    const rows = d.devices.map(x => el('tr', {},
      el('td', {}, el('strong', { text: x.name }), el('div', { class: 'muted', text: `${x.id} · v${x.app_version || '?'}` })),
      el('td', { text: x.username }),
      el('td', { text: x.platform || '—' }),
      el('td', { text: fmtTime(x.last_seen) }),
      el('td', {}, el('span', { class: `badge ${x.revoked ? 'off' : x.online ? '' : 'warn'}`, text: x.revoked ? 'revoked' : x.online ? 'online' : 'offline' })),
      el('td', { class: 'actions' },
        x.revoked ? null : el('button', { class: 'small', text: 'Disconnect', disabled: !x.online, onclick: async () => { try { await api('POST', `/api/admin/devices/${x.id}/disconnect`); toast('Disconnected'); await loadDevices(); } catch (e) { toast(e.message, true); } } }),
        x.revoked ? null : el('button', { class: 'small danger', text: 'Revoke', onclick: async () => { if (!confirm(`Revoke device ${x.name}?`)) return; try { await api('POST', `/api/admin/devices/${x.id}/revoke`); toast('Revoked'); await Promise.all([loadDevices(), loadOverview()]); } catch (e) { toast(e.message, true); } } }))));
    table.replaceChildren(el('thead', {}, head), el('tbody', {}, rows));
  }

  async function loadAudit() {
    const d = await api('GET', '/api/admin/audit?limit=200');
    const table = $('auditTable');
    const head = el('tr', {}, el('th', { text: 'Time' }), el('th', { text: 'Actor' }), el('th', { text: 'Action' }), el('th', { text: 'Target' }), el('th', { text: 'Detail' }));
    const rows = d.events.map(e => el('tr', {}, el('td', { text: fmtTime(e.ts) }), el('td', { text: e.actor }), el('td', {}, el('code', { text: e.action })), el('td', { class: 'muted', text: e.target }), el('td', { text: e.detail })));
    table.replaceChildren(el('thead', {}, head), el('tbody', {}, rows));
  }

  // Events
  $('loginBtn').addEventListener('click', async () => {
    $('loginMsg').textContent = '';
    try {
      const d = await api('POST', '/api/admin/login', { username: $('loginUser').value.trim(), password: $('loginPass').value });
      token = d.token; $('loginPass').value = ''; try { sessionStorage.setItem('fluxrelay_admin_token', token); } catch { /* ignore */ }
      await enterApp(d.user);
    } catch (e) { $('loginMsg').textContent = e.message === 'locked' ? 'Too many attempts. Try again later.' : 'Sign in failed.'; }
  });
  $('loginPass').addEventListener('keydown', (e) => { if (e.key === 'Enter') $('loginBtn').click(); });
  $('logoutBtn').addEventListener('click', async () => { try { await api('POST', '/api/v1/auth/logout'); } catch { /* ignore */ } logout(); });

  for (const btn of document.querySelectorAll('#tabs button[data-tab]')) {
    btn.addEventListener('click', () => {
      state.tab = btn.dataset.tab;
      for (const b of document.querySelectorAll('#tabs button[data-tab]')) b.classList.toggle('active', b === btn);
      for (const s of document.querySelectorAll('.tab')) s.hidden = s.id !== `tab-${state.tab}`;
    });
  }
  $('regSave').addEventListener('click', async () => { try { const d = await api('POST', '/api/admin/registration', { mode: $('regMode').value }); $('regMsg').textContent = `Saved: ${d.registrationMode}`; } catch (e) { $('regMsg').textContent = e.message; } });
  $('backupBtn').addEventListener('click', async () => { try { const d = await api('POST', '/api/admin/backup'); toast(`Backup created: ${d.file}`); } catch (e) { toast(e.message, true); } });

  $('createUserBtn').addEventListener('click', async () => {
    try {
      const d = await api('POST', '/api/admin/users', { username: $('newUser').value.trim(), password: $('newPass').value, role: $('newRole').value });
      $('newUser').value = ''; $('newPass').value = ''; $('userMsg').textContent = `Created ${d.user.username}`; await Promise.all([loadUsers(), loadOverview()]);
    } catch (e) { $('userMsg').textContent = e.message; }
  });
  $('createInviteBtn').addEventListener('click', async () => {
    try { const d = await api('POST', '/api/admin/invites', { maxUses: Number($('invUses').value) || 1, expiresInHours: Number($('invHours').value) || 72 }); $('newInvite').textContent = d.invite.code; await loadInvites(); }
    catch (e) { toast(e.message, true); }
  });
  $('refreshAudit').addEventListener('click', () => loadAudit().catch(e => toast(e.message, true)));

  (async () => {
    try { token = sessionStorage.getItem('fluxrelay_admin_token') || ''; } catch { token = ''; }
    if (!token) return showLogin();
    try { const me = await api('GET', '/api/v1/me'); if (me.user.role !== 'admin') { logout(); return; } await enterApp(me.user); }
    catch { logout(); }
  })();
})();
