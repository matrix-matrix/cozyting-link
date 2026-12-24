"""Mirror published Link releases from a dedicated CNB branch, without a PAT."""
from hashlib import sha256
import json
import os
import re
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
FIRST = (1, 0, 6)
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
    req = Request(url, data=body, headers=headers, method=method)
    for retry in range(3):
        try:
            with build_opener(SafeRedirect()).open(req, timeout=40) as response:
                result = response.read(limit+1)
                require(len(result) <= limit, 'response too large')
                return result
        except (URLError, TimeoutError) as e:
            if method != 'GET' or retry == 2 or (isinstance(e, HTTPError) and e.code < 500):
                raise
            time.sleep(2**retry)


def api(path='', method='GET', body=None):
    raw = request(API + path, method, body, private=True, limit=4*1024**2)
    return json.loads(raw) if raw else None


def git(*args):
    return subprocess.check_output(['git', *args], stderr=subprocess.PIPE)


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


def published(after):
    try:
        rows = json.loads(request(f'https://api.github.com/repos/{GH}/releases?per_page=30',limit=4194304))
        require(isinstance(rows,list) and rows, 'invalid GitHub release list')
        return sorted([r for r in rows if not r['draft'] and not r['prerelease']
                       and VERSION.fullmatch(r['tag_name']) and
                       version(r['tag_name']) >= FIRST and version(r['tag_name']) > after],
                      key=lambda r: version(r['tag_name']))
    except (URLError, TimeoutError):
        # GitHub's anonymous REST quota can be exhausted on shared workers.
        raw = request(PROJECT+'/releases/latest/download/update.json', limit=524288)
        feed = json.loads(raw)
        entry = feed['channels']['stable']
        tag = max(entry['tag'],feed['windows']['tag'],key=version)
        if version(tag) <= after:
            return []
        require(version(tag)[:2] == after[:2] and version(tag)[2]==after[2]+1, 'wait for REST to backfill')
        names = request(f'{PROJECT}/releases/download/{tag}/SHA256SUMS.txt',limit=4096).decode('ascii')
        assets = [{'name':line.split('  ')[1]} for line in names.splitlines()]
        return [dict(tag_name=tag,name='窝爱听·Link '+tag,body=entry['notes'],
                     assets=assets+[{'name':'SHA256SUMS.txt'}])]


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


def source(tag, files):
    version(tag)
    ref = 'refs/tags/'+tag
    git('-c','credential.helper=','fetch','--no-tags','--no-recurse-submodules',
        PROJECT+'.git',ref+':'+ref)
    sha = git('rev-parse',ref+'^{commit}').decode().strip()
    require(git('show',sha+':update.json') == files['update.json'],'tag differs from update.json')
    # Only fast-forward the release branch. Never move a previously published tag.
    git('push','origin',ref+':'+ref)
    git('push','origin',sha+':refs/heads/main')
    return sha


def upload(release, name, data):
    path = '/'+str(release['id'])+'/asset-upload-url'
    ticket = api(path, 'POST', dict(asset_name=name,size=len(data),overwrite=False))
    request(ticket['upload_url'],'PUT',data)
    check = urljoin(API+'/',ticket['verify_url'])
    require(check.startswith(API+'/'+str(release['id'])+'/asset-upload-confirmation/'), 'invalid receipt')
    request(check, 'POST', private=True)


def domestic_notes(body, tag):
    # Only translate our own download and documentation links. Keep the canonical
    # signed metadata, source attribution and links to other projects intact.
    version(tag)
    return (body.replace(PROJECT + '/releases/download/', PUBLIC + '/download/')
            .replace(PROJECT + '/blob/' + tag + '/', 'https://cnb.cool/' + CN + '/-/blob/' + tag + '/'))


def mirror(row):
    tag = row['tag_name']
    print('Checking',tag,flush=True)
    files = fetch(row)
    sha = source(tag, files)
    releases = api('?page=1&page_size=30')
    same = [r for r in releases if r['tag_name']==tag]
    if same:
        release, = same
        require(release['draft'], 'will not overwrite a public release')
    else:
        intro = (f'[安装与使用说明](https://cnb.cool/{CN}/-/blob/{tag}/INSTALL.md) · '
                 f'[GitHub 正式版]({PROJECT}/releases/tag/{tag})\n\n')
        release = api('', 'POST', dict(tag_name=tag, target_commitish=sha,
                      name=row['name'], body=intro+domestic_notes(row.get('body') or '', tag), draft=True,
                      prerelease=False, make_latest='false'))
    path = '/'+str(release['id'])
    existing = {a['name'] for a in (api(path).get('assets') or [])}
    require(existing<=files.keys(),'unrecognized draft attachment')
    for name, data in files.items():
        if name not in existing:
            print('Uploading', name, len(data), flush=True)
            upload(release, name, data)
    assets = api(path)['assets']
    require(len(assets)==len(files),'incomplete draft')
    for a in assets:
        data = files[a['name']]
        require(a['size']==len(data),'remote size mismatch')
        if (a.get('hash_algo') or '').lower().replace('-','')=='sha256':
            require(a['hash_value'].lower()==sha256(data).hexdigest(),'remote digest mismatch')
    require(current() < version(tag),'newer release present')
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
    rows = published(after)
    for row in rows:
        mirror(row)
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
