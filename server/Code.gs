/**
 * 테스트앱 실행기 — 그룹 출석 서버 + 대시보드 (구글 Apps Script)
 *
 * 하는 일
 *  1) 실행기가 테스트 앱을 열 때 보내는 기록(?id=…&name=…&app=…)을 '접속기록' 시트에 쌓습니다.
 *  2) 처음 보는 테스트 앱은 '앱' 시트에 자동으로 추가됩니다. (시작일은 첫 기록 날짜, 고쳐도 됨)
 *  3) 웹 앱 주소에 ?key=관리자키 를 붙여 열면 대시보드가 보입니다.
 *     - 앱별 14일 출석표: 내 앱을 그룹원 중 누가 매일 열었는지
 *     - 오늘 현황: 그룹원 × 앱, 오늘 열었는지
 *
 * 설치 방법은 같은 폴더의 README.md를 보세요.
 */

// ===== 설정 (여기만 바꾸세요) =====
const ADMIN_KEY      = 'change-me';  // 대시보드 비밀번호. 아무도 모르는 값으로 바꾸세요.
const TARGET_DAYS    = 14;           // 필요한 테스트 일수
const TARGET_TESTERS = 12;           // 필요한 테스터 수
const TZ = 'Asia/Seoul';
// ===================================

const SHEET_LOG  = '접속기록';
const SHEET_APPS = '앱';
const LOG_HEADERS = ['수신시각', '날짜', '시간', '기기ID', '이름', '기기 모델', '안드로이드', '실행기 버전', '앱 패키지', '앱 이름', '출처'];

/** 시트를 만들어 줍니다. 처음 한 번 실행하세요. */
function setup() {
  const ss = SpreadsheetApp.getActiveSpreadsheet();
  ensureSheet_(ss, SHEET_LOG, LOG_HEADERS);
  ensureSheet_(ss, SHEET_APPS, ['앱 패키지', '앱 이름', '테스트 시작일', '메모']);
}

function ensureSheet_(ss, name, headers) {
  let sh = ss.getSheetByName(name);
  if (!sh) sh = ss.insertSheet(name);
  if (sh.getLastRow() === 0) {
    sh.getRange(1, 1, 1, headers.length).setValues([headers]).setFontWeight('bold').setBackground('#f1f3f4');
    sh.setFrozenRows(1);
  }
  return sh;
}

function json_(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj)).setMimeType(ContentService.MimeType.JSON);
}

/** 모든 요청의 입구 */
function doGet(e) {
  const p = (e && e.parameter) || {};

  if (p.id) {                          // 실행기(또는 앱)가 보낸 기록
    recordVisit_(p);
    return json_({ ok: true });
  }
  if (p.key === ADMIN_KEY) {           // 대시보드
    const t = HtmlService.createTemplateFromFile('Dashboard');
    t.adminKey = ADMIN_KEY;
    return t.evaluate()
      .setTitle('테스터 출석 대시보드')
      .addMetaTag('viewport', 'width=device-width, initial-scale=1');
  }
  return ContentService.createTextOutput('OK');
}

function doPost(e) {
  let p = (e && e.parameter) || {};
  try {
    if (e && e.postData && e.postData.contents) p = Object.assign({}, p, JSON.parse(e.postData.contents));
  } catch (err) { /* 폼 형식이면 parameter로 들어옴 */ }
  return doGet({ parameter: p });
}

/** 시트에 넣기 전에 정리: 줄바꿈 제거, 수식으로 읽히는 첫 글자 막기, 길이 제한 */
function clean_(v, max) {
  return String(v == null ? '' : v).replace(/[\r\n\t]/g, ' ').replace(/^[=+\-@]/, "'").slice(0, max || 80);
}

function recordVisit_(p) {
  const lock = LockService.getScriptLock();
  lock.waitLock(10000);
  try {
    const ss = SpreadsheetApp.getActiveSpreadsheet();
    if (!ss.getSheetByName(SHEET_LOG) || !ss.getSheetByName(SHEET_APPS)) setup();
    const now = new Date();
    const day = Utilities.formatDate(now, TZ, 'yyyy-MM-dd');
    const app = clean_(p.app, 120);
    const appName = clean_(p.app_name, 60);
    ss.getSheetByName(SHEET_LOG).appendRow([
      now, "'" + day, "'" + Utilities.formatDate(now, TZ, 'HH:mm:ss'),
      clean_(p.id, 64), clean_(p.name, 40), clean_(p.model), clean_(p.os, 20),
      clean_(p.ver, 20), app, appName, clean_(p.src, 20)
    ]);

    if (app) {
      const as = ss.getSheetByName(SHEET_APPS);
      const pkgs = as.getLastRow() > 1 ? as.getRange(2, 1, as.getLastRow() - 1, 1).getValues().flat().map(String) : [];
      if (pkgs.indexOf(app) === -1) as.appendRow([app, appName, "'" + day, '']);
    }
  } finally {
    lock.releaseLock();
  }
}

function asDay_(v) {
  return v instanceof Date ? Utilities.formatDate(v, TZ, 'yyyy-MM-dd') : String(v || '').replace(/^'/, '').trim();
}

/** 대시보드가 부르는 함수 */
function getDashboardData(key, pkg) {
  if (key !== ADMIN_KEY) throw new Error('권한 없음');
  const ss = SpreadsheetApp.getActiveSpreadsheet();
  if (!ss.getSheetByName(SHEET_LOG) || !ss.getSheetByName(SHEET_APPS)) setup();
  const today = Utilities.formatDate(new Date(), TZ, 'yyyy-MM-dd');

  const ls = ss.getSheetByName(SHEET_LOG);
  const logs = ls.getLastRow() > 1
    ? ls.getRange(2, 1, ls.getLastRow() - 1, LOG_HEADERS.length).getValues().map(r => ({
        at: r[0] instanceof Date ? Utilities.formatDate(r[0], TZ, 'yyyy-MM-dd HH:mm') : String(r[0]),
        date: asDay_(r[1]), id: String(r[3]), name: String(r[4]), model: String(r[5]),
        os: String(r[6]), ver: String(r[7]), app: String(r[8]), appName: String(r[9])
      }))
    : [];

  const as = ss.getSheetByName(SHEET_APPS);
  const apps = as.getLastRow() > 1
    ? as.getRange(2, 1, as.getLastRow() - 1, 3).getValues()
        .filter(r => r[0])
        .map(r => ({ pkg: String(r[0]), name: String(r[1]) || String(r[0]), start: asDay_(r[2]) || today }))
    : [];

  return buildDashboard(today, logs, apps, pkg, TARGET_DAYS, TARGET_TESTERS);
}

/** 순수 집계 함수 (시트와 분리해서 테스트하기 쉽게) */
function buildDashboard(today, logs, apps, pkg, targetDays, targetTesters) {
  const DAY = 86400000;
  const ms = d => Date.parse(d + 'T00:00:00Z');

  // 그룹원 = 한 번이라도 기록을 보낸 기기. 이름은 가장 최근 것
  const people = {};
  logs.forEach(l => {
    if (!l.id) return;
    const p = people[l.id] || (people[l.id] = { id: l.id, name: '', last: '', model: '', os: '' });
    if (l.at >= p.last) {
      p.last = l.at; p.model = l.model; p.os = l.os;
      if (l.name) p.name = l.name;
    } else if (!p.name && l.name) p.name = l.name;
  });
  const peopleList = Object.values(people).map(p => Object.assign(p, { name: p.name || '(이름 없음)' }))
    .sort((a, b) => a.name.localeCompare(b.name));

  // 오늘 현황: 그룹원 × 앱
  const openedToday = {};
  logs.forEach(l => { if (l.date === today && l.app) openedToday[l.id + '|' + l.app] = true; });
  const matrix = peopleList.map(p => ({
    name: p.name,
    cells: apps.map(a => !!openedToday[p.id + '|' + a.pkg]),
    count: apps.filter(a => openedToday[p.id + '|' + a.pkg]).length
  }));

  // 선택한 앱의 14일 출석표
  const app = apps.find(a => a.pkg === pkg) || apps[0] || null;
  let appView = null;
  if (app) {
    const start = app.start;
    const todayIdx = Math.round((ms(today) - ms(start)) / DAY);
    const days = [];
    for (let i = 0; i < targetDays; i++) {
      const d = new Date(ms(start) + i * DAY);
      days.push((d.getUTCMonth() + 1) + '/' + d.getUTCDate());
    }
    const hits = {};   // id -> {dayIdx: true}
    const lastOpen = {};
    logs.forEach(l => {
      if (l.app !== app.pkg) return;
      const i = Math.round((ms(l.date) - ms(start)) / DAY);
      if (i >= 0 && i < targetDays) (hits[l.id] = hits[l.id] || {})[i] = true;
      if (!lastOpen[l.id] || l.at > lastOpen[l.id]) lastOpen[l.id] = l.at;
    });
    const rows = peopleList.map(p => {
      const h = hits[p.id] || {};
      const grid = days.map((_, i) => h[i] ? 'ok' : (i < todayIdx ? 'miss' : (i === todayIdx ? 'today' : 'future')));
      const attended = grid.filter(g => g === 'ok').length;
      const missed = grid.filter(g => g === 'miss').length;
      const joined = !!lastOpen[p.id];
      const status = !joined ? '안 열어 봄' : attended >= targetDays ? '완주' : missed === 0 ? '정상' : '누락 ' + missed + '일';
      return { name: p.name, id: p.id, model: p.model, os: p.os, last: lastOpen[p.id] || '-',
               grid, attended, missed, joined, status, todayOk: !!h[todayIdx] };
    }).sort((a, b) => (b.joined - a.joined) || (b.attended - a.attended) || a.name.localeCompare(b.name));

    const joinedRows = rows.filter(r => r.joined);
    appView = {
      pkg: app.pkg, name: app.name, start, today, todayIdx, days, targetDays, targetTesters,
      elapsed: Math.max(0, Math.min(targetDays, todayIdx + 1)),
      participants: joinedRows.length,
      todayCount: joinedRows.filter(r => r.todayOk).length,
      perfect: joinedRows.filter(r => r.missed === 0).length,
      completed: joinedRows.filter(r => r.attended >= targetDays).length,
      rows
    };
  }

  const recent = logs.filter(l => l.app).slice(-30).reverse().map(l => ({
    at: l.at, name: (people[l.id] && people[l.id].name) || l.name || '(이름 없음)', app: l.appName || l.app, model: l.model
  }));

  return { today, apps, selected: app ? app.pkg : null, appView, people: peopleList.length, matrix, recent };
}
