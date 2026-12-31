'use strict';
const routes = {
  both: ['听书 + 音乐', '多台小米音箱/小米家庭屏同步播放小说和音乐。', '手机和笔记本亮屏，客厅和卧室的家庭屏同时播放两路声音'],
  pc: ['电脑音乐', '两台家庭屏同步播放电脑音乐，手机本地朗读小说。', '仅笔记本亮屏，两台家庭屏播放电脑音乐'],
  phone: ['手机听书', '两台家庭屏同步播放手机朗读，电脑本地播放音乐。', '仅手机亮屏，两台家庭屏播放手机小说'],
  local: ['各自播放', '手机和电脑各自播放，两台家庭屏停止播放。', '手机和笔记本亮屏并各自播放，两台家庭屏熄屏，停止投送']
};
function buttons(attribute, update, initial) {
  const controls = [...document.querySelectorAll('button[data-' + attribute + ']')];
  if (!controls.length) return;
  function select(btn) {
    for (const c of controls) c.setAttribute('aria-pressed', String(c === btn));
    update(btn.dataset[attribute]);
  }
  for (const c of controls) c.addEventListener('click', () => select(c));
  select(controls.find(btn => btn.dataset[attribute] === initial) || controls[0]);
}
buttons('route', key => {
  document.querySelector('.demo').dataset.mode = key;
  const [track, caption, scene] = routes[key];
  document.getElementById('track').textContent = track;
  document.getElementById('where').textContent = caption;
  document.querySelector('.soundscape').setAttribute('aria-label', scene);
}, new URLSearchParams(location.search).get('mode'));
buttons('tab', key => {
  for (const p of document.querySelectorAll('.guide')) p.hidden = p.id !== key;
});
document.documentElement.classList.add('enhanced');

// Keep the verified static links if the latest published metadata cannot be read.
// Accept only the two known GitHub release paths. No arbitrary feed URLs or HTML.
async function refreshVersions() {
  const repo = 'matrix-matrix/cozyting-link';
  const res = await fetch('https://raw.githubusercontent.com/' + repo + '/main/update.json',
    {credentials: 'omit', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(5000)});
  if (!res.ok) return;
  const data = await res.json();
  if (data.repo !== repo || data.schema_version !== 1) return;
  for (const os of ['windows', 'android']) {
    const win = os === 'windows';
    const release = win ? data.windows : data.channels?.stable;
    const asset = win ? release : release?.android?.assets?.find(a => a.abi === 'arm64-v8a' && a.signed);
    if (!release || !asset || !/^\d+\.\d+\.\d+$/.test(release.version) || release.tag !== 'v' + release.version) continue;
    const file = win ? 'CozyTing-Windows-' + release.version + '-x64-Setup.exe' :
      'CozyTing-Link-Android-' + release.version + '-arm64-v8a.apk';
    const path = 'https://github.com/' + repo + '/releases/download/' + release.tag + '/' + file;
    if (asset.name !== file || asset.download_url !== path || !/^[a-f0-9]{64}$/i.test(asset.sha256)) continue;
    const a = document.querySelector('a[data-os="' + os + '"]');
    // A cached feed from before the Pages deployment must never roll back a download.
    const bundled = a.href.match(/\/releases\/download\/v(\d+\.\d+\.\d+)\//);
    if (bundled) {
      const old = bundled[1].split('.').map(Number);
      const next = release.version.split('.').map(Number);
      const change = next.findIndex((n, i) => n !== old[i]);
      if (change < 0 || next[change] < old[change]) continue;
    }
    a.href = path;
    a.querySelector('small').textContent = release.version + (win ? ' · x64' : ' · ARM64');
  }
}
if (document.querySelector('.demo')) refreshVersions().catch(() => {});

// A silent, in-page routing example. No access to the user's network or devices.
for (const panel of document.querySelectorAll('.assign-demo')) {
  const captions = panel.dataset.results.split('|');
  const update = [];
  for (const row of panel.querySelectorAll('.assign-row')) {
    const keys = Array.from(row.querySelectorAll('button'));
    const output = row.querySelector('output');
    const initial = keys.map(key => key.getAttribute('aria-pressed'));
    const paint = () => {
      const mask = keys.reduce((value, key, i) =>
        value | (key.getAttribute('aria-pressed') === 'true' ? 1 << i : 0), 0);
      output.textContent = captions[mask];
    };
    keys.forEach(key => key.addEventListener('click', () => {
      key.setAttribute('aria-pressed', String(key.getAttribute('aria-pressed') !== 'true'));
      paint();
    }));
    update.push(() => {
      keys.forEach((key, i) => key.setAttribute('aria-pressed', initial[i]));
      paint();
    });
    paint();
  }
  panel.querySelector('[data-reset]').addEventListener('click', () => update.forEach(reset => reset()));
}

// This preset comparison is local to the page. It never sends commands to Link.
for (const panel of document.querySelectorAll('.buffer-compare')) {
  const buttons = panel.querySelectorAll('button[data-buffer]');
  const hint = panel.querySelector('output');
  for (const button of buttons) {
    button.addEventListener('click', () => {
      for (const item of buttons) item.setAttribute('aria-pressed', String(item === button));
      hint.textContent = button.dataset.hint;
    });
  }
}

// Use the same two real app views for mouse, touch and keyboard users.
for (const demo of document.querySelectorAll('[data-dock-preview]')) {
  const handle = demo.querySelector('.dock-example');
  const image = handle.querySelector('img');
  const fold = demo.querySelector('[data-fold]');
  const theme = demo.querySelector('[data-theme]');
  const link = demo.querySelector('[data-screenshot]');
  let expanded = true;
  let dark = window.matchMedia('(prefers-color-scheme: dark)').matches;
  function updateDock() {
    const label = expanded ? handle.dataset.close : handle.dataset.open;
    handle.setAttribute('aria-expanded', String(expanded));
    handle.setAttribute('aria-label', label);
    fold.textContent = label;
    theme.textContent = dark ? theme.dataset.day : theme.dataset.night;
    demo.querySelector('.dock-stage').classList.toggle('is-dark', dark);
    image.alt = expanded ? image.dataset.alt : image.dataset.foldAlt;
    image.src = expanded ? (dark ? image.dataset.dark : image.dataset.light)
      : (dark ? image.dataset.foldDark : image.dataset.foldLight);
    link.href = link.dataset.base + (expanded ? 'home-' : 'folded-') + (dark ? 'night.png' : 'day.png');
  }
  function foldDock() {
    expanded = !expanded;
    updateDock();
  }
  handle.addEventListener('click', foldDock);
  fold.addEventListener('click', foldDock);
  theme.addEventListener('click', () => {
    dark = !dark;
    updateDock();
  });
  updateDock();
}
