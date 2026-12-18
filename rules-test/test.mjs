// 資料庫規則測試：在 Firebase 模擬器上，模擬管理員、成員、外人各種操作，確認該擋的有擋、該過的有過。
import { readFileSync } from 'node:fs';
import { initializeTestEnvironment, assertSucceeds, assertFails } from '@firebase/rules-unit-testing';

const env = await initializeTestEnvironment({
  projectId: 'demo-walkie',
  database: { rules: readFileSync('../database.rules.json', 'utf8'), host: '127.0.0.1', port: 9000 },
});

let pass = 0, fail = 0;
async function t(name, fn) {
  try { await fn(); pass++; console.log('  ✔', name); }
  catch (e) { fail++; console.log('  ✘', name, '\n     ', e?.message ?? e); }
}
const db = (uid) => env.authenticatedContext(uid).database();
const anon = () => env.unauthenticatedContext().database();
const now = Date.now();

console.log('管理員');
await t('未登入不能讀', () => assertFails(anon().ref('channels').get()));
await t('第一位可以自稱管理員', () => assertSucceeds(db('boss').ref('admins/boss').set(true)));
await t('有管理員之後，別人不能自稱', () => assertFails(db('amy').ref('admins/amy').set(true)));
await t('管理員可以指定別人', () => assertSucceeds(db('boss').ref('admins/carl').set(true)));
await t('管理員可以取消別人', () => assertSucceeds(db('boss').ref('admins/carl').remove()));

console.log('使用者資料');
await t('寫自己的資料', () => assertSucceeds(db('amy').ref('users/amy').set({ name: 'Amy', email: 'a@x.com' })));
await t('不能改別人的資料', () => assertFails(db('amy').ref('users/ben').set({ name: 'x' })));
await t('一般人不能看全部人員名單', () => assertFails(db('amy').ref('users').get()));
await t('管理員可以看全部人員', () => assertSucceeds(db('boss').ref('users').get()));

console.log('固定頻道');
await t('一般人不能建固定頻道', () => assertFails(db('amy').ref('channels/f1').set({ name: '倉庫組', type: 'fixed', createdBy: 'amy' })));
await t('管理員建固定頻道', () => assertSucceeds(db('boss').ref('channels/f1').set({ name: '倉庫組', type: 'fixed', createdBy: 'boss' })));
await t('一般人不能自己加入固定頻道', () => assertFails(db('amy').ref('channelMembers/f1/amy').set(true)));
await t('一般人不能把固定頻道加進自己清單', () => assertFails(db('amy').ref('userChannels/amy/f1').set(true)));
await t('管理員把 amy 加入', async () => {
  await assertSucceeds(db('boss').ref('channelMembers/f1/amy').set(true));
  await assertSucceeds(db('boss').ref('userChannels/amy/f1').set(true));
});
await t('名稱太長被擋', () => assertFails(db('boss').ref('channels/f2').set({ name: 'x'.repeat(31), type: 'fixed' })));

console.log('臨時頻道');
await t('開臨時頻道（代碼→頻道→成員）', async () => {
  const a = db('amy');
  await assertSucceeds(a.ref('tempCodes/482913').set('t1'));
  await assertSucceeds(a.ref('channels/t1').set({ name: 'Amy 的頻道', type: 'temp', code: '482913', memberCount: 1, createdBy: 'amy' }));
  await assertSucceeds(a.ref('channelMembers/t1/amy').set(true));
  await assertSucceeds(a.ref('userChannels/amy/t1').set(true));
});
await t('代碼已被佔用不能覆蓋', () => assertFails(db('ben').ref('tempCodes/482913').set('hack')));
await t('不能假冒別人建立頻道', () => assertFails(db('ben').ref('channels/t9').set({ name: 'x', type: 'temp', createdBy: 'amy', memberCount: 1 })));
await t('沒登入不能讀代碼', () => assertFails(anon().ref('tempCodes/482913').get()));
await t('不能列出全部代碼', () => assertFails(db('ben').ref('tempCodes').get()));
await t('用代碼找到頻道', () => assertSucceeds(db('ben').ref('tempCodes/482913').get()));
await t('別人不能偷改臨時頻道的代碼', () => assertFails(db('ben').ref('channels/t1/code').set('000000')));
for (const [i, u] of ['ben', 'cat', 'dan', 'eve', 'fay'].entries()) {
  await t(`${u} 加入（第 ${i + 2} 人）`, async () => {
    const d = db(u);
    await assertSucceeds(d.ref('channels/t1/memberCount').set(i + 2));
    await assertSucceeds(d.ref(`channelMembers/t1/${u}`).set(true));
    await assertSucceeds(d.ref(`userChannels/${u}/t1`).set(true));
  });
}
await t('第 7 人被擋（上限 6 人）', () => assertFails(db('gus').ref('channels/t1/memberCount').set(7)));
await t('人還多時不能刪頻道', () => assertFails(db('gus').ref('channels/t1').remove()));

console.log('在線與麥克風權');
await t('成員登記在線', () => assertSucceeds(db('amy').ref('presence/t1/amy').set({ name: 'Amy', join: 'j1', t: now })));
await t('不能替別人登記', () => assertFails(db('amy').ref('presence/t1/ben').set({ name: 'x', join: 'j' })));
await t('外人不能登記在線', () => assertFails(db('gus').ref('presence/t1/gus').set({ name: 'G', join: 'j' })));
await t('外人看不到在線名單', () => assertFails(db('gus').ref('presence/t1').get()));
await t('成員看得到在線名單', () => assertSucceeds(db('ben').ref('presence/t1').get()));
await t('amy 拿麥克風', () => assertSucceeds(db('amy').ref('floor/t1').set({ uid: 'amy', name: 'Amy', since: now })));
await t('ben 不能搶正在講的麥克風', () => assertFails(db('ben').ref('floor/t1').set({ uid: 'ben', name: 'Ben', since: now })));
await t('ben 不能放掉 amy 的麥克風', () => assertFails(db('ben').ref('floor/t1').remove()));
await t('不能假冒別人拿麥克風', () => assertFails(db('ben').ref('floor/f1').set({ uid: 'amy', since: now })));
await t('amy 放開', () => assertSucceeds(db('amy').ref('floor/t1').remove()));
await t('外人不能拿麥克風', () => assertFails(db('gus').ref('floor/t1').set({ uid: 'gus', since: now })));
await t('卡住的麥克風（超過 65 秒）可以被接手', async () => {
  await env.withSecurityRulesDisabled(async (c) => c.database().ref('floor/t1').set({ uid: 'cat', since: now - 120000 }));
  await assertSucceeds(db('ben').ref('floor/t1').set({ uid: 'ben', name: 'Ben', since: now }));
});

await t('管理員可看全部頻道在線狀態（網頁後台用）', () => assertSucceeds(db('boss').ref('presence').get()));
await t('管理員可看誰在說話（網頁後台用）', () => assertSucceeds(db('boss').ref('floor').get()));
await t('一般人不能看全部在線狀態', () => assertFails(db('amy').ref('presence').get()));
await t('切換通話模式', () => assertSucceeds(db('amy').ref('presence/t1/amy/call').set(true)));
await t('網頁後台一次加入成員（多路徑）', () => assertSucceeds(db('boss').ref().update({ 'channelMembers/t1/zed': true, 'userChannels/zed/t1': true })));
await t('網頁後台一次移出成員', () => assertSucceeds(db('boss').ref().update({ 'channelMembers/t1/zed': null, 'userChannels/zed/t1': null })));

console.log('連線訊息');
await t('ben 傳訊息給 amy', () => assertSucceeds(db('ben').ref('signal/t1/amy').push({ from: 'ben', t: 'offer', sdp: 'x' })));
await t('不能冒名傳訊息', () => assertFails(db('ben').ref('signal/t1/amy').push({ from: 'cat', t: 'offer' })));
await t('外人不能傳訊息', () => assertFails(db('gus').ref('signal/t1/amy').push({ from: 'gus', t: 'offer' })));
await t('amy 讀自己的收件匣', () => assertSucceeds(db('amy').ref('signal/t1/amy').get()));
await t('ben 不能偷看 amy 的收件匣', () => assertFails(db('ben').ref('signal/t1/amy').get()));
await t('amy 清空自己的收件匣', () => assertSucceeds(db('amy').ref('signal/t1/amy').remove()));

console.log('離開與刪除');
for (const [i, u] of ['fay', 'eve', 'dan', 'cat', 'ben'].entries()) {
  await t(`${u} 離開`, async () => {
    const d = db(u);
    await assertSucceeds(d.ref(`userChannels/${u}/t1`).remove());
    await assertSucceeds(d.ref(`channelMembers/t1/${u}`).remove());
    await assertSucceeds(d.ref('channels/t1/memberCount').set(5 - i));
  });
}
await t('最後一人離開後關閉頻道', async () => {
  const a = db('amy');
  await assertSucceeds(a.ref('userChannels/amy/t1').remove());
  await assertSucceeds(a.ref('channelMembers/t1/amy').remove());
  await assertSucceeds(a.ref('channels/t1/memberCount').set(0));
  await assertSucceeds(a.ref('tempCodes/482913').remove());
  await assertSucceeds(a.ref('channels/t1').remove());
});
await t('一般人不能刪固定頻道', () => assertFails(db('amy').ref('channels/f1').remove()));
await t('管理員刪固定頻道（含清理）', async () => {
  const b = db('boss');
  await assertSucceeds(b.ref('userChannels/amy/f1').remove());
  await assertSucceeds(b.ref('channelMembers/f1').remove());
  await assertSucceeds(b.ref('presence/f1').remove());
  await assertSucceeds(b.ref('floor/f1').remove());
  await assertSucceeds(b.ref('signal/f1').remove());
  await assertSucceeds(b.ref('channels/f1').remove());
});

await t('網頁後台一次刪除頻道（多路徑）', async () => {
  const b = db('boss');
  await assertSucceeds(b.ref('channels/f3').set({ name: '測試', type: 'fixed' }));
  await assertSucceeds(b.ref().update({ 'channelMembers/f3/amy': true, 'userChannels/amy/f3': true }));
  await assertSucceeds(b.ref().update({ 'userChannels/amy/f3': null, 'channelMembers/f3': null, 'presence/f3': null, 'floor/f3': null, 'signal/f3': null, 'channels/f3': null }));
});

console.log('最後一人離開房間，臨時頻道消失');
await t('建立 t2（amy、ben 兩人）', async () => {
  await assertSucceeds(db('amy').ref('tempCodes/555111').set('t2'));
  await assertSucceeds(db('amy').ref('channels/t2').set({ name: '兩人房', type: 'temp', code: '555111', memberCount: 1, createdBy: 'amy' }));
  await assertSucceeds(db('amy').ref().update({ 'channelMembers/t2/amy': true, 'userChannels/amy/t2': true }));
  await assertSucceeds(db('ben').ref('channels/t2/memberCount').set(2));
  await assertSucceeds(db('ben').ref().update({ 'channelMembers/t2/ben': true, 'userChannels/ben/t2': true }));
  await assertSucceeds(db('amy').ref('presence/t2/amy').set({ name: 'Amy', join: 'a' }));
  await assertSucceeds(db('ben').ref('presence/t2/ben').set({ name: 'Ben', join: 'b' }));
});
await t('amy 先離開房間：ben 還在，不能關頻道', async () => {
  await assertSucceeds(db('amy').ref('presence/t2/amy').remove());
  await assertFails(db('amy').ref('channels/t2').remove());
});
await t('外人不能關沒人的臨時頻道', async () => {
  await assertSucceeds(db('ben').ref('presence/t2/ben').remove());
  await assertFails(db('gus').ref('channels/t2').remove());
});
await t('ben 最後離開：關閉頻道並清理', async () => {
  const b = db('ben');
  await assertSucceeds(b.ref('channels/t2').remove());
  await assertSucceeds(b.ref('tempCodes/555111').remove());
  await assertSucceeds(b.ref('channelMembers/t2').remove());
  await assertSucceeds(b.ref('floor/t2').remove());
  await assertSucceeds(b.ref('signal/t2').remove());
  await assertSucceeds(b.ref('userChannels/ben/t2').remove());
});
await t('amy 清掉自己清單裡已消失的頻道', () => assertSucceeds(db('amy').ref('userChannels/amy/t2').remove()));
await t('不能清掉還存在的固定頻道', async () => {
  await assertSucceeds(db('boss').ref('channels/f9').set({ name: '保留', type: 'fixed' }));
  await assertSucceeds(db('boss').ref().update({ 'channelMembers/f9/amy': true, 'userChannels/amy/f9': true }));
  await assertFails(db('amy').ref('userChannels/amy/f9').remove());
  await assertFails(db('amy').ref('channelMembers/f9').remove());
  await assertFails(db('amy').ref('signal/f9').remove());
});

console.log('連線設定');
await t('一般人不能改 TURN', () => assertFails(db('amy').ref('config/turn').set({ urls: 'turn:x' })));
await t('管理員可以改 TURN', () => assertSucceeds(db('boss').ref('config/turn').set({ urls: 'turn:x', username: 'u', credential: 'p' })));
await t('登入者可以讀 TURN', () => assertSucceeds(db('amy').ref('config/turn').get()));

await env.cleanup();
console.log(`\n規則測試：通過 ${pass}，失敗 ${fail}`);
process.exit(fail ? 1 : 0);
