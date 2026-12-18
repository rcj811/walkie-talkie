// 資料層：正式模式連 Firebase；?demo 模式用假資料（只給版面測試用）
import { initializeApp } from 'firebase/app';
import { getAuth, GoogleAuthProvider, onAuthStateChanged, signInWithPopup, signOut } from 'firebase/auth';
import { getDatabase, ref, onValue, set, update, push, serverTimestamp } from 'firebase/database';

// 和 App 的 google-services.json 同一個專案
const FIREBASE = {
  apiKey: 'AIzaSyCRRrG-IbAGRO9FHg7u6TzipLGJ46zZu9o',
  authDomain: 'walkie-talkie-2fdc4.firebaseapp.com',
  databaseURL: 'https://walkie-talkie-2fdc4-default-rtdb.asia-southeast1.firebasedatabase.app',
  projectId: 'walkie-talkie-2fdc4',
  appId: '1:64767866097:android:557cd3c36c2be61b5b2550',
};

const WATCH = {
  users: 'users',
  admins: 'admins',
  channels: 'channels',
  members: 'channelMembers',
  presence: 'presence',
  floor: 'floor',
  turn: 'config/turn',
  serverOffset: '.info/serverTimeOffset',
};

export function createStore({ demo }) {
  return demo ? demoStore() : firebaseStore();
}

function firebaseStore() {
  const fb = initializeApp(FIREBASE);
  const auth = getAuth(fb);
  const db = getDatabase(fb);
  let unsubs = [];
  const toMe = (u) => u && { uid: u.uid, name: u.displayName || u.email || '管理員', email: u.email || '', photo: u.photoURL || '' };

  return {
    projectId: FIREBASE.projectId,
    onAuth: (cb) => onAuthStateChanged(auth, (u) => cb(toMe(u))),
    login: () => signInWithPopup(auth, new GoogleAuthProvider()),
    logout: () => signOut(auth),
    saveProfile: (me) => set(ref(db, `users/${me.uid}`), { name: me.name, email: me.email, photo: me.photo || null, lastSeen: serverTimestamp() }),
    watch(onData, onErr) {
      this.unwatch();
      for (const [key, path] of Object.entries(WATCH)) {
        unsubs.push(onValue(ref(db, path), (s) => onData(key, s.val()), (e) => { onErr?.(e); onData(key, null); }));
      }
    },
    unwatch() { unsubs.forEach((u) => u()); unsubs = []; },

    claimFirstAdmin: (uid) => set(ref(db, `admins/${uid}`), true),
    setAdmin: (uid, on) => set(ref(db, `admins/${uid}`), on ? true : null),

    async createFixed(name, uid) {
      const r = push(ref(db, 'channels'));
      await set(r, { name, type: 'fixed', createdBy: uid, createdAt: serverTimestamp() });
      return r.key;
    },
    rename: (cid, name) => set(ref(db, `channels/${cid}/name`), name),
    setMember: (cid, uid, add) => update(ref(db), {
      [`channelMembers/${cid}/${uid}`]: add ? true : null,
      [`userChannels/${uid}/${cid}`]: add ? true : null,
    }),
    deleteChannel(ch, memberUids) {
      const u = {};
      for (const m of memberUids) u[`userChannels/${m}/${ch.id}`] = null;
      Object.assign(u, {
        [`channelMembers/${ch.id}`]: null,
        [`presence/${ch.id}`]: null,
        [`floor/${ch.id}`]: null,
        [`signal/${ch.id}`]: null,
        [`channels/${ch.id}`]: null,
      });
      if (ch.code) u[`tempCodes/${ch.code}`] = null;
      return update(ref(db), u);
    },
    saveTurn: (urls, username, credential) =>
      set(ref(db, 'config/turn'), urls ? { urls, username: username.trim(), credential: credential.trim() } : null),
  };
}

// ---------------- 版面測試用假資料（?demo） ----------------
function demoStore() {
  const me = { uid: 'u1', name: '陳志明', email: 'boss@example.com', photo: '' };
  const d = {
    users: {
      u1: { name: '陳志明', email: 'boss@example.com' },
      u2: { name: '林美玲', email: 'meiling@example.com' },
      u3: { name: '王阿明', email: 'aming@example.com' },
      u4: { name: '張志豪', email: 'zhihao.chang.longname@example.com' },
      u5: { name: '黃小芳', email: 'fang@example.com' },
    },
    admins: { u1: true },
    channels: {
      c1: { name: '倉庫組', type: 'fixed' },
      c2: { name: '外送組', type: 'fixed' },
      c3: { name: '門市', type: 'fixed' },
      t1: { name: '週末盤點', type: 'temp', code: '482913', memberCount: 3 },
    },
    members: { c1: { u1: true, u2: true, u3: true }, c2: { u3: true, u4: true, u5: true }, t1: { u2: true, u4: true, u5: true } },
    presence: { c1: { u2: { name: '林美玲' }, u3: { name: '王阿明' } }, t1: { u4: { name: '張志豪' } } },
    floor: { c1: { uid: 'u2', name: '林美玲', since: Date.now() } },
    turn: null,
    serverOffset: 0,
  };
  let cb = null;
  const emit = (k) => cb && cb(k, structuredClone(d[k]));
  const later = (fn) => new Promise((r) => setTimeout(() => r(fn()), 120));
  return {
    projectId: 'demo',
    onAuth: (f) => setTimeout(() => f(new URLSearchParams(location.search).has('login') ? null : me), 50),
    login: async () => {},
    logout: async () => {},
    saveProfile: async () => {},
    watch(f) { cb = f; Object.keys(d).forEach(emit); },
    unwatch() { cb = null; },
    claimFirstAdmin: async () => {},
    setAdmin: (uid, on) => later(() => { on ? (d.admins[uid] = true) : delete d.admins[uid]; emit('admins'); }),
    createFixed: (name) => later(() => { const id = 'c' + Date.now(); d.channels[id] = { name, type: 'fixed' }; emit('channels'); return id; }),
    rename: (cid, name) => later(() => { d.channels[cid].name = name; emit('channels'); }),
    setMember: (cid, uid, add) => later(() => {
      d.members[cid] = d.members[cid] || {};
      add ? (d.members[cid][uid] = true) : delete d.members[cid][uid];
      emit('members');
    }),
    deleteChannel: (ch) => later(() => { delete d.channels[ch.id]; delete d.members[ch.id]; emit('channels'); emit('members'); }),
    saveTurn: (urls, username, credential) => later(() => { d.turn = urls ? { urls, username, credential } : null; emit('turn'); }),
  };
}
