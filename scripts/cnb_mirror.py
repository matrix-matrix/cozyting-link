"""Mirror published Link releases from a dedicated CNB branch, without a PAT."""
from email.utils import parsedate_to_datetime
from hashlib import sha256
from http.client import IncompleteRead
import json
import math
import os
import random
import re
import ssl
from pathlib import Path
import subprocess
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urljoin, urlsplit
from urllib.request import Request, HTTPRedirectHandler, build_opener

GH = 'matrix-matrix/cozyting-link'
CN = 'matrix-matrix-link/cozyting-link'
PROJECT = 'https://github.com/' + GH
API = 'https://api.cnb.cool/' + CN + '/-/releases'
PUBLIC = 'https://cnb.cool/' + CN + '/-/releases'
VERSION = re.compile(r'v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)')
MIRROR_START = (1, 0, 5)
FIRST = (1, 0, 6)
BASELINE = Path(__file__).with_name('release_baseline.json')
LIMIT = 128 * 1024 * 1024
SOURCES = {'github.com','api.github.com','release-assets.githubusercontent.com',
           'objects.githubusercontent.com','cnb.cool','asset.cnb.cool'}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def version(tag):
    match = VERSION.fullmatch(tag)
    require(match, 'invalid release tag')
    return tuple(map(int, match.groups()))


def valid(url):
    u = urlsplit(url)
    return u.scheme == 'https' and not u.username and not u.password and u.port in (None,443)


class SafeRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        require(not req.has_header('Authorization') and req.get_method() == 'GET'
                and valid(newurl) and urlsplit(newurl).hostname in SOURCES, 'unsafe redirect')
        return super().redirect_request(req, fp, code, msg, headers, newurl)


class ReadBudget:
    """Shared by all pages and attachments in one mirror process."""
    def __init__(self):
        self.retries = 8
        self.seconds = 190

    def wait(self, service, reason, attempt, delay):
        # Never shorten a server-specified wait to fit this run.
        if attempt >= 3 or self.retries == 0 or delay > self.seconds:
            print('Read retries stopped:', service, reason, 'limit reached', flush=True)
            return False
        delay += min(random.uniform(0, 1), self.seconds - delay)
        self.retries -= 1
        self.seconds -= delay
        print('Read retry:', service, reason, f'{attempt+1}/3 in {delay:.1f}s', flush=True)
        time.sleep(delay)
        return True


READS = ReadBudget()


def server_wait(headers, now):
    """Return the longest applicable lower bound, or None if unspecified."""
    waits = []
    value = headers.get('Retry-After', '').strip()
    if value:
        try:
            if value.isascii() and value.isdigit():
                waits.append(int(value))
            else:
                date = parsedate_to_datetime(value)
                if date.tzinfo:
                    waits.append(date.timestamp() - now)
        except (ValueError, OverflowError, OSError):
            pass
    if headers.get('X-RateLimit-Remaining') == '0':
        try:
            waits.append(int(headers.get('X-RateLimit-Reset', '')) - now)
        except (ValueError, OverflowError):
            pass
    return max(0, math.ceil(max(waits))) if waits else None


def read_delay(error, attempt):
    backoff = 2 ** (attempt + 1)
    if not isinstance(error, HTTPError):
        cause = getattr(error, 'reason', error)
        if isinstance(cause, ssl.SSLError):
            return None
        return backoff
    headers = error.headers or {}
    if error.code == 403:
        if urlsplit(error.url).hostname != 'api.github.com':
            return None
        # A bare GitHub 403 may be transient. Do not print the response, or
        # retry an explicit access denial. An unreadable error body is optional.
        try:
            message = error.read(4096).lower()
        except (OSError, IncompleteRead):
            message = b''
        if any(s in message for s in (b'bad credentials', b'not accessible', b'access denied',
                                      b'permission denied', b'requires authentication', b'blocked')):
            return None
    elif error.code not in (408, 429, 500, 502, 503, 504):
        return None
    wait = server_wait(headers, time.time())
    if wait is None and error.code in (403, 429):
        # GitHub secondary limit without a reset time: wait at least a minute.
        return 60 * 2**attempt
    return max(backoff, wait or 0)


def request(url, method='GET', body=None, private=False, limit=LIMIT):
    require(valid(url), 'HTTPS required')
    headers = {'User-Agent':'CozyTing-Link-Release-Mirror'}
    if private:
        require(url.startswith(API+'/') or url == API or url.startswith(API+'?'), 'invalid CNB API')
        headers['Accept'] = 'application/vnd.cnb.api+json'
        headers['Authorization'] = 'Bearer ' + os.environ['CNB_TOKEN']
    elif method == 'GET':
        require(urlsplit(url).hostname in SOURCES, 'invalid public origin')
    if isinstance(body, dict):
        body = json.dumps(body).encode()
        headers['Content-Type'] = 'application/json'
    if method == 'PUT':
        headers['Content-Type'] = 'application/octet-stream'
    attempt = 0
    while True:
        # A fresh request discards any partial download and redirect state.
        req = Request(url, data=body, headers=headers, method=method)
        try:
            with build_opener(SafeRedirect()).open(req, timeout=40) as response:
                result = response.read(limit+1)
                require(len(result) <= limit, 'response too large')
                return result
        except (URLError, TimeoutError, ConnectionError, IncompleteRead) as e:
            try:
                # A timed-out write may already have succeeded on CNB.
                if method != 'GET' or body is not None:
                    raise
                delay = read_delay(e, attempt)
            finally:
                if isinstance(e, HTTPError):
                    e.close()
            reason = f'HTTP {e.code}' if isinstance(e, HTTPError) else type(e).__name__
            if delay is None or not READS.wait(urlsplit(url).hostname, reason, attempt, delay):
                raise
            attempt += 1


def api(path='', method='GET', body=None):
    raw = request(API + path, method, body, private=True, limit=4*1024**2)
    return json.loads(raw) if raw else None


def git(*args, timeout=None):
    return subprocess.check_output(['git', *args], stderr=subprocess.PIPE, timeout=timeout)


def validate(tag, files):
    version(tag)
    manifest = json.loads(files['update.json'])
    require(manifest['repo'] == GH and manifest['schema_version'] == 1, 'incorrect manifest')
    stable = manifest['channels']['stable']
    win = manifest['windows']
    require(not stable['prerelease'] and max(version(stable['tag']),version(win['tag'])) == version(tag),
            'channel mismatch')
    apk, = stable['android']['assets']
    require(apk['signed'] and apk['abi']=='arm64-v8a' and win['arch']=='x64' and win['signature'],
            'unsigned package or wrong platform')
    want = {'update.json', 'SHA256SUMS.txt'}
    for release, asset, platform, name in (
        (stable,apk,'Android','CozyTing-Link-Android-{}-arm64-v8a.apk'),
        (win,win,'Windows','CozyTing-Windows-{}-x64-Setup.exe')):
        v = release['tag'][1:]
        filename = name.format(v)
        require(release['version']==v and asset['name']==filename and
                asset['download_url']==f"{PROJECT}/releases/download/v{v}/{filename}", 'asset mismatch')
        want.add(filename)
        want.add(f'CozyTing-{platform}-{tag[1:]}-source.zip')
        data = files[filename]
        require(len(data)==asset['size_bytes'] and sha256(data).hexdigest()==asset['sha256'], 'bad package')
    require(want==set(files), 'unexpected release contents')
    lines = files['SHA256SUMS.txt'].decode('ascii').splitlines()
    expected = {sha256(files[n]).hexdigest()+'  '+n for n in want-{'SHA256SUMS.txt'}}
    require(len(lines)==len(expected) and set(lines)==expected, 'checksum mismatch')


def current():
    latest = api('/latest')
    tag = latest['tag_name']
    require(not latest.get('draft') and not latest.get('prerelease'), 'invalid mirror baseline')
    return version(tag)


def all_pages(read):
    rows = []
    for page in range(1, 101):
        batch = read(page)
        require(isinstance(batch, list), 'invalid release list')
        rows.extend(batch)
        if len(batch) < 30:
            return rows
    raise ValueError('release pagination limit')


def github_releases():
    url = f'https://api.github.com/repos/{GH}/releases?per_page=30&page='
    return all_pages(lambda page: json.loads(request(url + str(page), limit=4194304)))


def cnb_releases():
    return all_pages(lambda page: api(f'?page={page}&page_size=30'))


def tag_refs(remote):
    attempt = 0
    while True:
        try:
            raw = git('-c', 'credential.helper=', 'ls-remote', '--tags', '--refs', remote, timeout=45)
            break
        except subprocess.TimeoutExpired:
            if not READS.wait('git ls-remote', 'timeout', attempt, 2 ** (attempt + 1)):
                raise
            attempt += 1
    lines = raw.decode().splitlines()
    tags = {}
    for line in lines:
        sha, ref = line.split('\t')
        require(ref.startswith('refs/tags/') and re.fullmatch('[0-9a-f]{40}', sha), 'invalid tag ref')
        tags[ref[10:]] = sha
    require(tags, 'empty remote tag list')
    return tags


def stable_rows(rows):
    result = {}
    for row in rows:
        tag = row['tag_name']
        if not row['draft'] and not row['prerelease'] and VERSION.fullmatch(tag):
            require(tag not in result, 'duplicate release ' + tag)
            result[tag] = row
    return result


def github_files(row):
    tag = row['tag_name']
    result = {}
    for a in row['assets']:
        name = a['name']
        require(re.fullmatch(r'[\w.-]{1,150}', name, re.ASCII) and name not in result
                and '..' not in name and name != '.', 'invalid attachment name ' + tag)
        require(a['state'] == 'uploaded' and re.fullmatch('sha256:[a-f0-9]{64}', a.get('digest') or '')
                and 0 < a['size'] <= LIMIT, 'incomplete GitHub metadata ' + tag)
        result[name] = [a['id'], a['size'], a['digest'][7:]]
    require(result, 'empty GitHub release ' + tag)
    return result


def file_set(tag, files, expected, origin):
    require(files.keys() == expected.keys(), f'{origin} attachment list changed {tag}')
    for name in expected:
        require(files[name] == expected[name], f'{origin} attachment changed {tag}/{name}')


def check_download(url, size, digest, label):
    data = request(url, limit=size)
    require(len(data) == size and sha256(data).hexdigest() == digest, 'download mismatch ' + label)


def check_mirror_assets(row, expected, download):
    tag = row['tag_name']
    if not row.get('assets'):
        row = api('/' + str(row['id']))
    assets = row.get('assets') or []
    by_name = {a['name']: a for a in assets}
    require(len(assets) == len(by_name) and by_name.keys() == expected.keys(),
            'CNB attachment list changed ' + tag)
    for name, (_, size, digest) in expected.items():
        item = by_name[name]
        label = f'CNB {tag}/{name}'
        require(item['size'] == size, 'size mismatch ' + label)
        if (item.get('hash_algo') or '').lower().replace('-', '') == 'sha256':
            require((item.get('hash_value') or '').lower() == digest, 'digest mismatch ' + label)
        if download:
            check_download(f'{PUBLIC}/download/{tag}/{name}', size, digest, label)


def audit(baseline, gh_rows, cn_rows, gh_tags, cn_tags, latest, download=False):
    # Pin original object IDs, not the branch named in target_commitish.
    for tag, sha in baseline['tags'].items():
        require(gh_tags.get(tag) == sha, 'GitHub tag missing or moved ' + tag)
    gh, cn = stable_rows(gh_rows), stable_rows(cn_rows)
    for tag, saved in baseline['releases'].items():
        require(tag in gh and gh[tag]['id'] == saved['id'], 'GitHub release missing or replaced ' + tag)
        file_set(tag, github_files(gh[tag]), saved['files'], 'GitHub')
    require(cn and latest == max(map(version, cn)), 'CNB latest pointer mismatch')
    require(latest >= FIRST, 'CNB latest regressed')
    for tag in cn_tags:
        if VERSION.fullmatch(tag) and version(tag) >= MIRROR_START:
            require(tag in gh and cn_tags[tag] == gh_tags.get(tag), 'unmatched CNB tag ' + tag)
            require(tag in cn or any(r['tag_name'] == tag and r['draft'] for r in cn_rows),
                    'CNB release missing for tag ' + tag)
    pending = []
    checked = 0
    for tag in cn:
        require(tag in gh, 'GitHub release missing for mirror ' + tag)
    for tag, row in gh.items():
        v = version(tag)
        if v < MIRROR_START:
            continue
        require(tag in gh_tags, 'GitHub tag missing ' + tag)
        if tag not in baseline['releases']:
            require(v > FIRST and row.get('immutable') is True, 'expected immutable GitHub release ' + tag)
        files = github_files(row)
        if v > latest:
            pending.append(row)
            continue
        require(tag in cn, 'CNB release missing ' + tag)
        require(cn_tags.get(tag) == gh_tags[tag], 'CNB tag missing or moved ' + tag)
        check_mirror_assets(cn[tag], files, download)
        checked += len(files)
    print('Audit OK: GitHub', len(gh), 'releases', sum(len(r['assets']) for r in gh.values()),
          'files, pinned tags', len(baseline['tags']), 'CNB', len(cn), 'releases', checked,
          'files, anonymous downloads', checked if download else 0, flush=True)
    return sorted(pending, key=lambda r: version(r['tag_name']))


def fetch(row):
    tag = row['tag_name']
    version(tag)
    entries = row['assets']
    require(len(entries)==6, 'wait for complete release')
    files = {}
    for asset in entries:
        name = asset['name']
        require(re.fullmatch(r'CozyTing-[\w.-]{1,110}|SHA256SUMS\.txt|update\.json', name,re.ASCII),
                'unexpected asset name')
        data = request(f'{PROJECT}/releases/download/{tag}/{name}')
        require(len(data)==asset.get('size',len(data)), 'incomplete release file')
        if asset.get('digest'):
            require(asset['digest']=='sha256:'+sha256(data).hexdigest(),'GitHub digest mismatch')
        files[name] = data
    validate(tag,files)
    return files


def source(tag, files, expected_ref):
    version(tag)
    ref = 'refs/tags/'+tag
    git('-c','credential.helper=','fetch','--no-tags','--no-recurse-submodules',
        PROJECT+'.git',ref+':'+ref)
    require(git('rev-parse', ref).decode().strip() == expected_ref, 'GitHub tag changed during sync')
    sha = git('rev-parse',ref+'^{commit}').decode().strip()
    require(git('show',sha+':update.json') == files['update.json'],'tag differs from update.json')
    # Fast-forward only. If this fails, leave no orphan tag on CNB.
    git('push','origin',sha+':refs/heads/main')
    return sha


def upload(release, name, data):
    # CNB can accept another draft file of the same name even with
    # overwrite=False. Never trust a previous listing or a signed ticket.
    path = '/' + str(release['id'])

    def check_slot():
        state = api(path)
        require(state['draft'] is True and state['tag_name'] == release['tag_name']
                and state['id'] == release['id'], 'upload target is no longer our draft')
        require(not any(a['name'] == name for a in (state.get('assets') or [])),
                'refusing duplicate attachment ' + release['tag_name'] + '/' + name)

    check_slot()
    ticket = api(path + '/asset-upload-url', 'POST', dict(asset_name=name, size=len(data), overwrite=False))
    check_slot()
    request(ticket['upload_url'], 'PUT', data)
    check = urljoin(API+'/',ticket['verify_url'])
    require(check.startswith(API+'/'+str(release['id'])+'/asset-upload-confirmation/'), 'invalid receipt')
    check_slot()
    request(check, 'POST', private=True)


def domestic_notes(body, tag):
    # Only translate our own download and documentation links. Keep the canonical
    # signed metadata, source attribution and links to other projects intact.
    version(tag)
    return (body.replace(PROJECT + '/releases/download/', PUBLIC + '/download/')
            .replace(PROJECT + '/blob/' + tag + '/', 'https://cnb.cool/' + CN + '/-/blob/' + tag + '/'))


def destination(tag):
    same = [r for r in cnb_releases() if r['tag_name'] == tag]
    require(not same or (len(same) == 1 and same[0]['draft']), 'will not overwrite a public release')
    require(current() < version(tag), 'newer release present')
    return same[0]['id'] if same else None


def mirror(row, expected_ref):
    tag = row['tag_name']
    print('Checking',tag,flush=True)
    draft_id = destination(tag)
    files = fetch(row)
    # A concurrent job could have finished while a GitHub download backed off.
    require(destination(tag) == draft_id, 'release changed during download')
    sha = source(tag, files, expected_ref)
    # Without the original tag, even a draft creates a different annotated
    # tag on CNB. Never move a tag to reconcile different objects.
    ref = 'refs/tags/' + tag
    git('push', 'origin', ref + ':' + ref)
    require(destination(tag) == draft_id, 'release changed during tag sync')
    if draft_id is not None:
        release = dict(id=draft_id, tag_name=tag)
    else:
        intro = (f'[安装与使用说明](https://cnb.cool/{CN}/-/blob/{tag}/INSTALL.md) · '
                 f'[GitHub 正式版]({PROJECT}/releases/tag/{tag})\n\n')
        release = api('', 'POST', dict(tag_name=tag, target_commitish=sha,
                      name=row['name'], body=intro+domestic_notes(row.get('body') or '', tag), draft=True,
                      prerelease=False, make_latest='false'))
    path = '/'+str(release['id'])
    draft = api(path)
    require(draft['draft'] and draft['tag_name'] == tag and draft['id'] == release['id'],
            'release is no longer our draft')
    previous = draft.get('assets') or []
    existing = {a['name'] for a in previous}
    require(len(existing) == len(previous) and existing <= files.keys(), 'unrecognized draft attachment')
    for item in previous:
        data = files[item['name']]
        require((item.get('hash_algo') or '').lower().replace('-', '') == 'sha256'
                and item['size'] == len(data)
                and (item.get('hash_value') or '').lower() == sha256(data).hexdigest(),
                'cannot verify existing draft attachment')
    for name, data in files.items():
        if name not in existing:
            print('Uploading', name, len(data), flush=True)
            upload(release, name, data)
    draft = api(path)
    require(draft['draft'] and draft['tag_name'] == tag and draft['id'] == release['id'], 'draft state changed')
    assets = draft['assets']
    require(len(assets) == len(files) and {a['name'] for a in assets} == files.keys(), 'incomplete draft')
    for a in assets:
        data = files[a['name']]
        require(a['size']==len(data),'remote size mismatch')
        require((a.get('hash_algo') or '').lower().replace('-', '') == 'sha256'
                and (a.get('hash_value') or '').lower() == sha256(data).hexdigest(),
                'remote digest mismatch')
    require(current() < version(tag), 'newer release present')
    api(path,'PATCH',dict(draft=False,prerelease=False,make_latest='true'))
    for name, data in files.items():
        require(request(f'{PUBLIC}/download/{tag}/{name}')==data,'public download mismatch')
    require(current()==version(tag),'latest pointer not updated')
    print('Published',tag,sha,'verified all assets',flush=True)


def run():
    require(os.environ.get('CNB_REPO_SLUG')==CN and os.environ.get('CNB_BRANCH')=='codex/cnb-sync',
            'unexpected mirror repository or branch')
    after = current()
    print('CNB latest',after,flush=True)
    require(sys.argv[1:] in ([], ['--verify-downloads']), 'invalid arguments')
    baseline = json.loads(BASELINE.read_text(encoding='utf-8'))
    # A latest-only feed cannot establish the integrity of older releases.
    # If REST is unavailable, report an incomplete audit and retry next time.
    gh_rows = github_releases()
    cn_rows = cnb_releases()
    gh_tags = tag_refs(PROJECT + '.git')
    cn_tags = tag_refs('https://cnb.cool/' + CN + '.git')
    download = '--verify-downloads' in sys.argv or any(version(t) > after for t in stable_rows(gh_rows))
    rows = audit(baseline, gh_rows, cn_rows, gh_tags, cn_tags, after, download)
    for row in rows:
        mirror(row, gh_tags[row['tag_name']])
    print('Release check complete:',len(rows))


if __name__=='__main__':
    try:
        run()
    except Exception as e:
        # Never print authorization headers, signed object URLs, or git credentials.
        import traceback
        print('Sync stopped',type(e).__name__,getattr(e,'code',''),
              str(e)[:100] if type(e) in (ValueError, KeyError) else '',
              [x.lineno for x in traceback.extract_tb(e.__traceback__) if x.filename==__file__])
        sys.exit(1)
