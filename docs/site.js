'use strict';
const routes = {
  both: ['听书 + 音乐', '小米音箱/小米家庭屏同步播放小说和音乐。'],
  pc: ['电脑音乐', '两个房间播放电脑音乐，小说留在手机。'],
  phone: ['手机听书', '两个房间播放手机小说，电脑在本地播放。'],
  local: ['音箱已停投', '手机和电脑各自在本地播放，配对保留。']
};
function buttons(attribute, update) {
  const controls = [...document.querySelectorAll('button[data-' + attribute + ']')];
  function select(btn) {
    for (const c of controls) c.setAttribute('aria-pressed', String(c === btn));
    update(btn.dataset[attribute]);
  }
  for (const c of controls) c.addEventListener('click', () => select(c));
  select(controls[0]);
}
buttons('route', key => {
  document.querySelector('.demo').dataset.mode = key;
  document.getElementById('track').textContent = routes[key][0];
  document.getElementById('where').textContent = routes[key][1];
});
buttons('tab', key => {
  for (const p of document.querySelectorAll('.guide')) p.hidden = p.id !== key;
});
document.documentElement.classList.add('enhanced');

// Keep the verified static links if the latest published metadata cannot be read.
// Accept only the two known GitHub release paths. No arbitrary feed URLs or HTML.
async function refreshVersions() {
  const repo = 'matrix-matrix/cozyting';
  const res = await fetch('https://raw.githubusercontent.com/' + repo + '/cozyting-link/update.json',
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
    a.href = path;
    a.querySelector('small').textContent = release.version + (win ? ' · x64' : ' · ARM64');
  }
}
refreshVersions().catch(() => {});
