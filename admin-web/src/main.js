// 隨身Call 管理後台（電腦版）
// 資料和 App 共用同一個 Firebase Realtime Database，結構見 app/src/main/java/.../core/Repo.kt
import { Radio, Users, Settings, LogOut, Plus, Trash2, Pencil, Search, Heart, ShieldCheck } from 'lucide';
import { createStore } from './store.js';

// ---------------- 小工具 ----------------
const ICONS = { Radio, Users, Settings, LogOut, Plus, Trash2, Pencil, Search, Heart, ShieldCheck };
function svg([tag, attrs, children = []]) {
  const a = Object.entries(attrs).map(([k, v]) => `${k}="${v}"`).join(' ');
  return `<${tag} ${a}>${children.map(svg).join('')}</${tag}>`;
}
const icon = (n) => svg(['svg', { ...ICONS[n][1], class: 'icon', 'aria-hidden': 'true' }, ICONS[n][2]]);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const cleanName = (s) => String(s || '').trim().replace(/\s+/g, ' ').slice(0, 30);
const SPONSOR = 'https://portaly.cc/rcj811/support';
const TEMP_MAX = 6;
const FLOOR_STALE_MS = 65000;

function avatar(name, photo, size = 36) {
  const img = photo ? `<img src="${esc(photo)}" alt="" referrerpolicy="no-referrer" loading="lazy" onerror="this.remove()">` : '';
  return `<span class="avatar" style="width:${size}px;height:${size}px">${esc((name || '?').slice(0, 1))}${img}</span>`;
}

let toastTimer;
function toast(msg, err = false) {
  const t = document.getElementById('toast');
  t.textContent = msg;
  t.className = 'show' + (err ? ' err' : '');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => (t.className = ''), 3200);
}
function friendly(e) {
  const m = e?.message || String(e);
  if (/permission/i.test(m)) return '權限不足（你可能不是管理員，或資料庫規則尚未發布）';
  if (/popup-closed|cancelled-popup/i.test(m)) return '已取消登入';
  if (/popup-blocked/i.test(m)) return '瀏覽器擋住了登入視窗，請允許彈出視窗後再試';
  if (/unauthorized-domain/i.test(m)) return '這個網址還沒加入 Firebase 授權網域';
  if (/network/i.test(m)) return '網路連不上，請檢查網路';
  return m;
}
async function run(fn, okMsg) {
  try { await fn(); if (okMsg) toast(okMsg); } catch (e) { console.error(e); toast(friendly(e), true); }
}

// 對話框（取代 prompt / confirm，樣式一致）
function ask({ title, body = '', input = null, ok = '確定', danger = false }) {
  return new Promise((resolve) => {
    const d = document.createElement('dialog');
    d.innerHTML = `
      <form method="dialog">
        <h3>${esc(title)}</h3>
        ${body ? `<p>${esc(body)}</p>` : ''}
        ${input !== null ? `<label class="field"><span class="sr">${esc(title)}</span><input class="input" name="v" maxlength="30" value="${esc(input)}" required></label>` : ''}
        <div class="actions">
          <button class="btn ghost" value="cancel" type="button" data-x>取消</button>
          <button class="btn ${danger ? 'danger' : 'primary'}" value="ok">${esc(ok)}</button>
        </div>
      </form>`;
    document.body.appendChild(d);
    const done = (v) => { d.close(); d.remove(); resolve(v); };
    d.querySelector('[data-x]').onclick = () => done(null);
    d.addEventListener('cancel', () => done(null));
    d.querySelector('form').onsubmit = (ev) => {
      ev.preventDefault();
      done(input !== null ? d.querySelector('input').value : true);
    };
    d.showModal();
    d.querySelector('input')?.select();
  });
}

// ---------------- 狀態 ----------------
const demo = new URLSearchParams(location.search).has('demo');
const store = createStore({ demo });
const S = {
  phase: 'loading', // loading | login | denied | ready
  me: null,
  loginErr: '',
  view: 'channels',
  selected: null,
  memberQuery: '',
  peopleQuery: '',
  drafts: {}, // 輸入到一半的文字，資料更新重畫時保留
  data: { users: {}, admins: {}, channels: {}, members: {}, presence: {}, floor: {}, turn: null },
  serverOffset: 0,
};
const app = document.getElementById('app');

store.onAuth((me) => {
  S.me = me;
  S.loginErr = '';
  if (!me) { S.phase = 'login'; store.unwatch(); render(); return; }
  S.phase = 'loading';
  render();
  store.saveProfile(me).catch(() => {});
  store.watch((key, val) => {
    S.data[key] = val ?? (key === 'turn' ? null : {});
    if (key === 'admins') S.phase = val && val[me.uid] ? 'ready' : 'denied';
    if (key === 'serverOffset') S.serverOffset = val || 0;
    render();
  }, (e) => { console.warn(e); });
});

// ---------------- 衍生資料 ----------------
const now = () => Date.now() + (S.serverOffset || 0);
function channelList() {
  return Object.entries(S.data.channels || {})
    .map(([id, c]) => ({ id, ...c }))
    .filter((c) => c.name)
    .sort((a, b) => a.name.localeCompare(b.name, 'zh-Hant'));
}
function userList() {
  return Object.entries(S.data.users || {})
    .map(([uid, u]) => ({ uid, name: u.name || '（未命名）', email: u.email || '', photo: u.photo || '' }))
    .sort((a, b) => a.name.localeCompare(b.name, 'zh-Hant'));
}
const membersOf = (cid) => Object.keys(S.data.members?.[cid] || {});
const onlineOf = (cid) => Object.entries(S.data.presence?.[cid] || {}).map(([uid, p]) => ({ uid, ...p }));
function speakerOf(cid) {
  const f = S.data.floor?.[cid];
  return f && f.uid && (f.since || 0) >= now() - FLOOR_STALE_MS ? f : null;
}
const channelsOfUser = (uid) => channelList().filter((c) => S.data.members?.[c.id]?.[uid]);

// ---------------- 畫面 ----------------
function render() {
  const focusId = document.activeElement?.id;
  const caret = document.activeElement?.selectionStart;
  if (S.phase === 'loading') app.innerHTML = `<div class="login"><div class="login-panel"><div class="lcd"><span class="lcd-title">連線中…</span></div></div></div>`;
  else if (S.phase === 'login' || S.phase === 'denied') app.innerHTML = loginView();
  else app.innerHTML = shellView();
  bind();
  if (focusId) {
    const el = document.getElementById(focusId);
    if (el) { el.focus(); if (caret != null && el.setSelectionRange) el.setSelectionRange(caret, caret); }
  }
}

function loginView() {
  const denied = S.phase === 'denied';
  const noAdmin = denied && Object.keys(S.data.admins || {}).length === 0;
  return `
  <div class="login">
    <section class="login-device">
      <div>
        <div class="brand">隨身Call · ADMIN</div>
        <h1>頻道、人員、權限，在這裡一次管好。</h1>
        <p>和手機 App 用同一個帳號系統。員工用 Google 登入 App 一次，就會出現在人員名單，再把他勾進頻道即可。</p>
      </div>
      <div class="speaker-grill" aria-hidden="true">${'<i></i>'.repeat(56)}</div>
    </section>
    <section class="login-panel">
      <div class="lcd"><span class="lcd-title">CH-ADMIN</span><span class="lcd-sub">${denied ? 'NO ACCESS' : 'STANDBY'}</span></div>
      ${denied ? `
        <h2>${noAdmin ? '系統還沒有管理員' : '這個帳號不是管理員'}</h2>
        <p class="muted">${esc(S.me?.email || '')}</p>
        <p class="muted">${noAdmin ? '第一位按下的人會成為管理員，之後由管理員指定其他人。' : '請其他管理員在「人員」頁把你設為管理員，或換一個帳號登入。'}</p>
        <div class="actions">
          ${noAdmin ? `<button class="btn primary" data-act="claim">${icon('ShieldCheck')}我要當管理員</button>` : ''}
          <button class="btn" data-act="logout">${icon('LogOut')}換帳號</button>
        </div>` : `
        <h2>管理員登入</h2>
        <p class="muted">請用管理員的 Google 帳號登入。</p>
        <button class="btn primary" data-act="login" style="width:100%">用 Google 帳號登入</button>`}
      ${S.loginErr ? `<p class="err">${esc(S.loginErr)}</p>` : ''}
    </section>
  </div>`;
}

function shellView() {
  const chs = channelList();
  const navs = [
    ['channels', 'Radio', '頻道', chs.length],
    ['people', 'Users', '人員', userList().length],
    ['settings', 'Settings', '連線設定', ''],
  ];
  return `
  <div class="shell">
    <nav class="rail" aria-label="主選單">
      <div class="brand"><b>隨身Call</b><span class="lcd">管理後台</span></div>
      ${navs.map(([v, ic, label, n]) => `
        <button class="nav-btn ${S.view === v ? 'on' : ''}" data-view="${v}" aria-current="${S.view === v ? 'page' : 'false'}">
          ${icon(ic)}<span>${label}</span><span class="count">${n}</span>
        </button>`).join('')}
      <div class="rail-foot">
        <div class="me">${avatar(S.me.name, S.me.photo, 32)}<div class="who"><div>${esc(S.me.name)}</div><div class="muted small">${esc(S.me.email)}</div></div></div>
        <button class="btn ghost" data-act="logout">${icon('LogOut')}登出</button>
        <a class="sponsor" href="${SPONSOR}" target="_blank" rel="noopener">${icon('Heart')}贊助開發者</a>
      </div>
    </nav>
    <main>${S.view === 'channels' ? channelsView(chs) : S.view === 'people' ? peopleView() : settingsView()}</main>
  </div>`;
}

function channelItem(c) {
  const online = onlineOf(c.id).length;
  const sp = speakerOf(c.id);
  const sub = c.type === 'temp'
    ? `代碼 <span class="mono">${esc(c.code)}</span>．${c.memberCount || 0}/${TEMP_MAX} 人`
    : `${membersOf(c.id).length} 位成員`;
  return `<li><button class="ch-item ${S.selected === c.id ? 'on' : ''}" data-ch="${c.id}">
    <span class="ch-badge">${esc(c.name.slice(0, 1))}</span>
    <span class="meta"><span class="name">${esc(c.name)}</span>
      <span class="sub">${sub}${online ? `．<span class="dot ${sp ? 'talk' : 'on'}"></span>${online} 在線` : ''}</span></span>
  </button></li>`;
}

function channelsView(chs) {
  const fixed = chs.filter((c) => c.type !== 'temp');
  const temp = chs.filter((c) => c.type === 'temp');
  if (!S.selected || !chs.find((c) => c.id === S.selected)) S.selected = fixed[0]?.id || temp[0]?.id || null;
  const sel = chs.find((c) => c.id === S.selected);
  return `
  <header class="page-head">
    <div><h1>頻道</h1><p>固定頻道由你建立並指定成員；臨時頻道是員工自己開的，你可以關閉它。</p></div>
  </header>
  <div class="split">
    <section class="panel" aria-label="頻道清單">
      <form class="new-row" data-form="new">
        <label class="sr" for="newName">新頻道名稱</label>
        <input class="input" id="newName" data-draft="newName" value="${esc(S.drafts.newName || '')}" placeholder="新頻道名稱，例：倉庫組" maxlength="30">
        <button class="btn primary" type="submit">${icon('Plus')}建立</button>
      </form>
      <div class="group-label">固定頻道</div>
      ${fixed.length ? `<ul class="ch-list">${fixed.map(channelItem).join('')}</ul>` : `<div class="empty">還沒有固定頻道，在上方輸入名稱建立第一個。</div>`}
      <div class="group-label">臨時頻道</div>
      ${temp.length ? `<ul class="ch-list">${temp.map(channelItem).join('')}</ul>` : `<div class="empty">目前沒有人開臨時頻道。</div>`}
    </section>
    <section class="panel detail" aria-label="頻道詳細">${sel ? channelDetail(sel) : `<div class="empty">選左邊的頻道來管理成員。</div>`}</section>
  </div>`;
}

function channelDetail(c) {
  const isTemp = c.type === 'temp';
  const members = new Set(membersOf(c.id));
  const online = onlineOf(c.id);
  const sp = speakerOf(c.id);
  const q = S.memberQuery.trim().toLowerCase();
  const users = userList()
    .filter((u) => !q || u.name.toLowerCase().includes(q) || u.email.toLowerCase().includes(q))
    .sort((a, b) => (members.has(b.uid) - members.has(a.uid)));
  const onlineSet = new Set(online.map((o) => o.uid));
  return `
    <div class="lcd">
      <div style="flex:1;min-width:0"><div class="lcd-title">${esc(c.name)}</div><div class="lcd-sub">${isTemp ? 'TEMP CHANNEL' : 'FIXED CHANNEL'}</div></div>
      ${isTemp ? `<span class="lcd-code">${esc(c.code)}</span>` : ''}
    </div>
    <div class="stats">
      <div class="stat"><div class="k">成員</div><div class="v">${isTemp ? (c.memberCount || 0) : members.size}</div></div>
      <div class="stat"><div class="k">現在在線</div><div class="v">${online.length}</div></div>
      <div class="stat"><div class="k">誰在說話</div><div class="v text">${sp ? esc(sp.name) : '—'}</div></div>
    </div>
    <div class="actions">
      <button class="btn" data-act="rename">${icon('Pencil')}改名稱</button>
      <button class="btn danger" data-act="delete">${icon('Trash2')}${isTemp ? '關閉臨時頻道' : '刪除頻道'}</button>
    </div>
    ${isTemp ? `
      <div class="member-head"><h2>目前在線</h2></div>
      ${online.length ? `<ul class="people">${online.map((o) => `<li class="person in">${avatar(o.name, o.photo)}<div class="who"><div>${esc(o.name)}</div></div><span class="dot ${sp?.uid === o.uid ? 'talk' : 'on'}"></span></li>`).join('')}</ul>`
        : `<div class="empty">沒有人在線上。臨時頻道的成員由員工用代碼自行加入。</div>`}
    ` : `
      <div class="member-head">
        <h2>成員</h2><span class="muted small">勾選就加入，取消就移出</span>
        <label class="sr" for="memberQuery">搜尋人員</label>
        <input class="input" id="memberQuery" placeholder="搜尋姓名或 Email" value="${esc(S.memberQuery)}">
      </div>
      ${users.length ? `<ul class="people">${users.map((u) => `
        <li class="person ${members.has(u.uid) ? 'in' : ''}">
          ${avatar(u.name, u.photo)}
          <div class="who"><div>${esc(u.name)} ${onlineSet.has(u.uid) ? '<span class="dot on" title="在線"></span>' : ''}</div><div class="mail">${esc(u.email)}</div></div>
          <label class="check"><input type="checkbox" data-member="${u.uid}" ${members.has(u.uid) ? 'checked' : ''}><span>${members.has(u.uid) ? '已加入' : '加入'}</span></label>
        </li>`).join('')}</ul>`
        : `<div class="empty">${q ? '找不到符合的人。' : '還沒有人員。請員工先用 Google 登入 App 一次。'}</div>`}
    `}`;
}

function peopleView() {
  const q = S.peopleQuery.trim().toLowerCase();
  const admins = S.data.admins || {};
  const users = userList().filter((u) => !q || u.name.toLowerCase().includes(q) || u.email.toLowerCase().includes(q));
  return `
  <header class="page-head">
    <div><h1>人員</h1><p>員工用 Google 登入 App 一次就會出現在這裡。</p></div>
    <span class="spacer"></span>
    <label class="sr" for="peopleQuery">搜尋人員</label>
    <input class="input" id="peopleQuery" style="max-width:280px" placeholder="搜尋姓名或 Email" value="${esc(S.peopleQuery)}">
  </header>
  <section class="panel">
    ${users.length ? `<table class="table">
      <thead><tr><th>人員</th><th>所屬頻道</th><th style="width:140px">權限</th></tr></thead>
      <tbody>${users.map((u) => {
        const chs = channelsOfUser(u.uid);
        const isAdm = !!admins[u.uid];
        return `<tr>
          <td><div class="cell-person">${avatar(u.name, u.photo)}<div style="min-width:0"><div>${esc(u.name)}</div><div class="muted small">${esc(u.email)}</div></div></div></td>
          <td><div class="chips">${chs.length ? chs.map((c) => `<span class="chip ${c.type === 'temp' ? '' : 'amber'}">${esc(c.name)}</span>`).join('') : '<span class="muted small">尚未加入頻道</span>'}</div></td>
          <td><button class="toggle ${isAdm ? 'on' : ''}" data-admin="${u.uid}" aria-pressed="${isAdm}">${isAdm ? '管理員' : '設為管理員'}</button></td>
        </tr>`;
      }).join('')}</tbody></table>`
      : `<div class="empty">${q ? '找不到符合的人。' : '還沒有人員。'}</div>`}
  </section>`;
}

function settingsView() {
  const t = S.data.turn || {};
  return `
  <header class="page-head"><div><h1>連線設定</h1><p>進階設定，大多數情況不用改。</p></div></header>
  <div class="settings">
    <section class="panel panel-pad">
      <h2 style="margin:0 0 4px;font-size:20px">TURN 轉接伺服器（選填）</h2>
      <p>少數網路環境（公司防火牆、部分行動網路）手機之間直接連不上，需要轉接伺服器幫忙傳聲音。沒有就留空，存檔後員工下次進頻道生效。</p>
      <form data-form="turn">
        <label class="field"><span>網址（多個用逗號分隔，例：turn:turn.example.com:3478）</span><input class="input" name="urls" id="turn_urls" data-draft="turn_urls" value="${esc(S.drafts.turn_urls ?? t.urls)}"></label>
        <label class="field"><span>帳號</span><input class="input" name="username" id="turn_username" data-draft="turn_username" value="${esc(S.drafts.turn_username ?? t.username)}" autocomplete="off"></label>
        <label class="field"><span>密碼</span><input class="input" name="credential" id="turn_credential" data-draft="turn_credential" type="password" value="${esc(S.drafts.turn_credential ?? t.credential)}" autocomplete="new-password"></label>
        <button class="btn primary" type="submit">儲存連線設定</button>
      </form>
    </section>
    <section class="panel panel-pad" style="margin-top:24px">
      <h2 style="margin:0 0 12px;font-size:20px">系統資訊</h2>
      <dl class="kv">
        <dt>Firebase 專案</dt><dd>${esc(store.projectId)}</dd>
        <dt>管理員人數</dt><dd>${Object.keys(S.data.admins || {}).length}</dd>
        <dt>App 下載頁</dt><dd><a href="download" style="color:var(--color-primary)">${esc(location.origin)}/download</a>（傳給員工安裝）</dd>
      </dl>
    </section>
  </div>`;
}

// ---------------- 事件 ----------------
function bind() {
  app.querySelectorAll('[data-view]').forEach((b) => (b.onclick = () => { S.view = b.dataset.view; render(); }));
  app.querySelectorAll('[data-ch]').forEach((b) => (b.onclick = () => { S.selected = b.dataset.ch; S.memberQuery = ''; render(); }));

  const act = (name, fn) => app.querySelectorAll(`[data-act="${name}"]`).forEach((b) => (b.onclick = fn));
  act('login', async () => {
    try { await store.login(); } catch (e) { S.loginErr = friendly(e); render(); }
  });
  act('logout', () => store.logout());
  act('claim', () => run(() => store.claimFirstAdmin(S.me.uid), '你現在是管理員'));
  act('rename', async () => {
    const c = channelList().find((x) => x.id === S.selected); if (!c) return;
    const v = await ask({ title: '改頻道名稱', input: c.name, ok: '儲存' });
    const name = cleanName(v);
    if (name) run(() => store.rename(c.id, name), '已改名');
  });
  act('delete', async () => {
    const c = channelList().find((x) => x.id === S.selected); if (!c) return;
    const ok = await ask({
      title: `${c.type === 'temp' ? '關閉' : '刪除'}「${c.name}」？`,
      body: '頻道裡的人會被移出，正在對講的人會自動斷線，無法復原。',
      ok: c.type === 'temp' ? '關閉' : '刪除', danger: true,
    });
    if (ok) run(() => store.deleteChannel(c, membersOf(c.id)), '已刪除');
  });

  const newForm = app.querySelector('[data-form="new"]');
  if (newForm) newForm.onsubmit = (e) => {
    e.preventDefault();
    const name = cleanName(newForm.querySelector('input').value);
    if (!name) { toast('請輸入頻道名稱', true); return; }
    run(async () => { S.selected = await store.createFixed(name, S.me.uid); S.drafts.newName = ''; render(); }, `已建立「${name}」`);
  };

  app.querySelectorAll('[data-member]').forEach((cb) => (cb.onchange = () =>
    run(() => store.setMember(S.selected, cb.dataset.member, cb.checked))));

  app.querySelectorAll('[data-admin]').forEach((b) => (b.onclick = async () => {
    const uid = b.dataset.admin;
    const isAdm = !!S.data.admins?.[uid];
    if (isAdm && Object.keys(S.data.admins).length <= 1) { toast('至少要保留一位管理員', true); return; }
    if (isAdm && uid === S.me.uid) { toast('不能取消自己的管理員，請由其他管理員處理', true); return; }
    if (!isAdm) {
      const u = S.data.users?.[uid];
      const ok = await ask({ title: `把 ${u?.name || '這位'} 設為管理員？`, body: '管理員可以建立、刪除頻道和管理所有人員。', ok: '設為管理員' });
      if (!ok) return;
    }
    run(() => store.setAdmin(uid, !isAdm));
  }));

  app.querySelectorAll('[data-draft]').forEach((el) => (el.oninput = () => { S.drafts[el.dataset.draft] = el.value; }));
  for (const id of ['memberQuery', 'peopleQuery']) {
    const el = document.getElementById(id);
    if (el) el.oninput = () => { S[id] = el.value; render(); };
  }

  const turnForm = app.querySelector('[data-form="turn"]');
  if (turnForm) turnForm.onsubmit = (e) => {
    e.preventDefault();
    const f = new FormData(turnForm);
    const urls = String(f.get('urls') || '').trim();
    if (urls && !urls.split(/[,\s]+/).every((u) => /^(turns?|stun):/.test(u))) {
      toast('網址要以 turn: 或 turns: 開頭', true); return;
    }
    run(() => store.saveTurn(urls, String(f.get('username') || ''), String(f.get('credential') || '')), '已儲存，員工下次進頻道生效');
  };
}

render();
