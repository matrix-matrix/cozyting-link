"""Offline release gates. All files and failure conditions are synthetic."""
from hashlib import sha256
from io import BytesIO, StringIO
from email.message import Message
from email.utils import formatdate
import sys
from pathlib import Path
import json
import unittest
from unittest.mock import patch, call

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'scripts'))
import cnb_mirror as sync


class RetryTest(unittest.TestCase):
    url = 'https://api.github.com/repos/' + sync.GH + '/releases'

    def setUp(self):
        def start(p):
            self.addCleanup(p.stop)
            return p.start()
        start(patch.object(sync, 'READS', sync.ReadBudget()))
        start(patch.dict(sync.os.environ, CNB_TOKEN='test-secret'))
        start(patch.object(sync.random, 'uniform', return_value=0))
        start(patch.object(sync.time, 'time', return_value=1700000000))
        self.sleep = start(patch.object(sync.time, 'sleep'))
        self.log = start(patch('sys.stdout', new_callable=StringIO))
        self.open = start(patch.object(sync, 'build_opener')).return_value.open

    def error(self, code, headers=None, body=b'', url=None):
        h = Message()
        for name, value in (headers or {}).items():
            h[name] = value
        return sync.HTTPError(url or self.url, code, 'secret-reason', h, BytesIO(body))

    def test_pages_retry_only_failed_read_and_hide_error_contents(self):
        err = self.error(403, body=b'secret-body')
        self.open.side_effect = [BytesIO(json.dumps(list(range(30))).encode()), err,
                                 sync.URLError(TimeoutError()), self.error(502), BytesIO(b'[30]')]
        self.assertEqual(sync.github_releases(), list(range(31)))
        self.assertEqual([c.args[0].full_url[-1] for c in self.open.call_args_list], list('12222'))
        self.assertEqual(self.sleep.call_args_list, [call(60), call(4), call(8)])
        self.assertTrue(err.closed)
        self.assertIn('HTTP 403', self.log.getvalue())
        self.assertNotIn('secret', self.log.getvalue())

    def test_rate_limits_respect_server_time(self):
        for code, h, delay in [
            (403, {'X-RateLimit-Remaining':'0', 'X-RateLimit-Reset':'1700000022'}, 22),
            (429, {'retry-after':'5', 'x-ratelimit-remaining':'0', 'x-ratelimit-reset':'1700000008'}, 8),
            (429, {'Retry-After':formatdate(1700000013, usegmt=True)}, 13),
            (403, {'Retry-After':'invalid'}, 60), (429, {}, 60),
            (503, {'Retry-After':'9'}, 9), (408, {}, 2)
        ]:
            with self.subTest(code=code, headers=h):
                self.open.side_effect = [self.error(code, h), BytesIO(b'ok')]
                self.assertEqual(sync.request(self.url), b'ok')
                self.sleep.assert_called_once_with(delay)
                self.sleep.reset_mock()

    def test_excessive_wait_stops_without_early_retry(self):
        self.open.side_effect = self.error(403, {'X-RateLimit-Remaining':'0',
                                                'X-RateLimit-Reset':'1700003600'})
        with self.assertRaises(sync.HTTPError):
            sync.request(self.url)
        self.sleep.assert_not_called()
        self.assertEqual(self.open.call_count, 1)

    def test_request_and_process_limits(self):
        self.open.side_effect = TimeoutError('secret')
        for attempts in [4, 4, 3, 1]:
            self.open.reset_mock()
            with self.assertRaises(TimeoutError):
                sync.request(self.url)
            self.assertEqual(self.open.call_count, attempts)
        self.assertEqual(self.sleep.call_count, 8)
        self.assertNotIn('secret', self.log.getvalue())

    def test_cumulative_wait_budget_and_partial_download(self):
        self.open.side_effect = [sync.IncompleteRead(b'untrusted'), ConnectionResetError(), BytesIO(b'clean')]
        self.assertEqual(sync.request(self.url), b'clean')
        self.open.side_effect = [self.error(429) for _ in range(3)]
        with self.assertRaises(sync.HTTPError):
            sync.request(self.url)
        self.assertEqual(self.sleep.call_args_list, [call(2), call(4), call(60), call(120)])

    def test_permanent_denials_tls_and_integrity_errors_are_terminal(self):
        for e in [self.error(401), self.error(403, body=b'{"message":"Resource not accessible"}'),
                  self.error(403, url=sync.API), self.error(404),
                  sync.URLError(sync.ssl.SSLCertVerificationError()), ValueError('bad redirect')]:
            with self.subTest(error=type(e).__name__):
                self.open.side_effect = e
                with self.assertRaises(type(e)):
                    sync.request(self.url)
        self.open.side_effect = [BytesIO(b'bad')]
        with self.assertRaisesRegex(ValueError, 'download mismatch'):
            sync.check_download(self.url, 3, '0'*64, 'test')
        self.sleep.assert_not_called()

    def test_writes_never_replayed_on_uncertain_outcome(self):
        for method in ('POST', 'PUT', 'PATCH', 'DELETE'):
            for e in [TimeoutError(), self.error(503), self.error(429), ConnectionResetError()]:
                with self.subTest(method=method, error=type(e).__name__):
                    self.open.reset_mock()
                    self.open.side_effect = e
                    with self.assertRaises(type(e)):
                        sync.request(sync.API, method, b'payload', private=True)
                    self.assertEqual(self.open.call_count, 1)
        self.sleep.assert_not_called()
        self.assertNotIn('test-secret', self.log.getvalue())

    def test_tag_read_timeout_only_retries_listing(self):
        line = b'a'*40 + b'\trefs/tags/v1.2.3\n'
        with patch.object(sync, 'git', side_effect=[sync.subprocess.TimeoutExpired('git',45),line]) as git:
            self.assertEqual(sync.tag_refs(sync.PROJECT+'.git'), {'v1.2.3':'a'*40})
            self.assertEqual(git.call_count, 2)
            self.assertTrue(all('ls-remote' in c.args for c in git.call_args_list))

    def test_failed_inventory_cannot_reach_a_write(self):
        self.open.side_effect = [self.error(403) for _ in range(4)]
        with patch.dict(sync.os.environ, CNB_REPO_SLUG=sync.CN, CNB_BRANCH='codex/cnb-sync'), \
                patch.object(sync, 'current', return_value=(1,0,6)), patch.object(sys,'argv',['script']), \
                patch.object(sync,'mirror') as publish, patch.object(sync,'git') as git:
            with self.assertRaises(sync.HTTPError):
                sync.run()
            self.assertEqual(self.open.call_count, 3)
            self.assertTrue(all(c.args[0].get_method() == 'GET' for c in self.open.call_args_list))
            publish.assert_not_called()
            git.assert_not_called()


class MirrorTest(unittest.TestCase):
    def setUp(self):
        self.files = {}
        def record(system, name):
            data = system.encode()
            self.files[name] = data
            self.files[f'CozyTing-{system}-1.0.6-source.zip'] = b'source'
            return dict(version='1.0.6',tag='v1.0.6',name=name,size_bytes=len(data),
                        sha256=sha256(data).hexdigest(),
                        download_url=f'{sync.PROJECT}/releases/download/v1.0.6/{name}')
        win = record('Windows','CozyTing-Windows-1.0.6-x64-Setup.exe')
        apk = record('Android','CozyTing-Link-Android-1.0.6-arm64-v8a.apk')
        entry = dict(tag='v1.0.6', version='1.0.6',prerelease=False,
                     android=dict(assets=[dict(apk,abi='arm64-v8a',signed=True)]))
        self.feed = dict(schema_version=1, repo=sync.GH, channels=dict(stable=entry),
                         windows=dict(win, arch='x64', signature='example'))
        self.update()

    def update(self):
        self.files['update.json'] = json.dumps(self.feed).encode()
        self.files['SHA256SUMS.txt'] = ''.join(
            f'{sha256(data).hexdigest()}  {name}\n'
            for name,data in self.files.items() if name!='SHA256SUMS.txt').encode()

    def test_valid_and_tampered(self):
        sync.validate('v1.0.6',self.files)
        for k in self.files:
            with self.assertRaises((ValueError,UnicodeError)):
                sync.validate('v1.0.6',{**self.files,k:b'x'+self.files[k]})

    def test_substituted_url_fails_even_with_new_checksum(self):
        self.feed['windows']['download_url']='https://other.invalid/x.exe'
        self.update()
        with self.assertRaises(ValueError):
            sync.validate('v1.0.6',self.files)

    def test_no_drafts_prereleases_or_existing(self):
        rows=[dict(tag_name=t,draft=d,prerelease=p) for t,d,p in [
            ('v1.0.6',False,False),('v1.0.7',True,False),('v1.0.8',False,True),
            ('v1.0.10',False,False),('v1.0.9',False,False),('v1.0.11-rc',False,False)]]
        with patch.object(sync,'request',return_value=json.dumps(rows)):
            self.assertEqual(list(sync.stable_rows(sync.github_releases())), ['v1.0.6','v1.0.10','v1.0.9'])
        with patch.object(sync, 'cnb_releases', return_value=rows), patch.object(sync, 'source') as push:
            with self.assertRaisesRegex(ValueError, 'not overwrite'):
                sync.mirror(rows[0], 'a'*40)
            push.assert_not_called()

    def test_pagination_and_duplicate_detection(self):
        rows = [dict(tag_name=f'v2.0.{n}', draft=False, prerelease=False) for n in range(42)]
        pages = sync.all_pages(lambda n: rows[(n-1)*30:n*30])
        self.assertEqual(pages, rows)
        with self.assertRaisesRegex(ValueError, 'duplicate'):
            sync.stable_rows(rows+rows[:1])

    def fixtures(self):
        gh, cn, tags = [], [], {}
        pin = dict(tags={}, releases={})
        for n in (5, 6, 7, 8):
            tag = f'v1.0.{n}'
            tags[tag] = str(n) * 40
            a = dict(id=n, name='update.json', size=4, digest='sha256:'+sha256(b'live').hexdigest(),
                     state='uploaded')
            gh.append(dict(tag_name=tag, id=n, draft=False, prerelease=False, assets=[a], immutable=n>6))
            if n < 7:
                pin['tags'][tag] = tags[tag]
                pin['releases'][tag] = dict(id=n, files=sync.github_files(gh[-1]))
                cn.append(dict(tag_name=tag, draft=False, prerelease=False,
                               assets=[dict(name=a['name'], size=4, hash_algo='sha256', hash_value=a['digest'][7:])]))
        return pin, gh[::-1], cn, tags, pin['tags'].copy(), (1,0,6)

    def test_history_before_pending(self):
        inputs = self.fixtures()
        self.assertEqual([r['tag_name'] for r in sync.audit(*inputs)], ['v1.0.7','v1.0.8'])
        with patch.object(sync, 'request', return_value=b'live') as download:
            sync.audit(*inputs, download=True)
            self.assertEqual(download.call_count, 2)

    def test_drift_stops_synchronization(self):
        for change in (
            lambda b,g,c,t,u: t.pop('v1.0.5'),
            lambda b,g,c,t,u: t.update({'v1.0.6':'e'*40}),
            lambda b,g,c,t,u: u.pop('v1.0.5'),
            lambda b,g,c,t,u: u.update({'v1.0.6':'e'*40}),
            lambda b,g,c,t,u: g.pop(),
            lambda b,g,c,t,u: c.pop(0),
            lambda b,g,c,t,u: c.pop(),
            lambda b,g,c,t,u: g[-1].update(id=999),
            lambda b,g,c,t,u: g[-1]['assets'][0].update(id=999),
            lambda b,g,c,t,u: g[-1]['assets'][0].update(digest='sha256:'+'a'*64),
            lambda b,g,c,t,u: g[0].update(immutable=False),
            lambda b,g,c,t,u: c[0]['assets'][0].update(size=5),
            lambda b,g,c,t,u: c[0]['assets'][0].update(hash_value='b'*64),
            lambda b,g,c,t,u: c[0]['assets'][0].update(name='surprise.exe'),
            lambda b,g,c,t,u: u.update({'v1.0.7':'7'*40}),
        ):
            inputs = self.fixtures()
            change(*inputs[:-1])
            with self.subTest(line=change.__code__.co_firstlineno), self.assertRaises(ValueError):
                sync.audit(*inputs)

    def test_same_size_substitution_without_api_digest(self):
        inputs = self.fixtures()
        inputs[2][0]['assets'][0].pop('hash_algo')
        with patch.object(sync, 'request', return_value=b'evil'):
            with self.assertRaisesRegex(ValueError, 'download mismatch'):
                sync.audit(*inputs, download=True)

    def test_no_writes_after_corrupt_history(self):
        from os import environ
        b,g,c,t,u,v = self.fixtures()
        c[0]['assets'][0]['size'] += 1
        with patch.dict(environ, CNB_REPO_SLUG=sync.CN, CNB_BRANCH='codex/cnb-sync'), \
                patch.object(sync, 'current', return_value=v), patch.object(sys,'argv',['script']), \
                patch.object(sync,'BASELINE') as baseline, patch.object(sync,'github_releases',return_value=g), \
                patch.object(sync,'cnb_releases',return_value=c), patch.object(sync,'tag_refs',side_effect=[t,u]), \
                patch.object(sync, 'request', return_value=b'live'), patch.object(sync,'mirror') as write:
            baseline.read_text.return_value = json.dumps(b)
            with self.assertRaisesRegex(ValueError, 'size mismatch'):
                sync.run()
            write.assert_not_called()

    def test_staged_publication(self):
        tag, sha = 'v99.0.0', 'a'*40
        draft = dict(id=7, tag_name=tag, draft=True, assets=[])
        row = dict(tag_name=tag, name='Example')
        files = self.files
        def handle(path='', method='GET', body=None):
            if method == 'POST':
                push.assert_called_once_with('push', 'origin', f'refs/tags/{tag}:refs/tags/{tag}')
                self.assertTrue(body['draft'])
            elif method == 'PATCH':
                self.assertEqual(len(draft['assets']), 6)
                self.assertFalse(body['draft'])
            return draft
        def upload(release, name, data):
            draft['assets'].append(dict(name=name,size=len(data),hash_algo='sha256',
                                        hash_value=sha256(data).hexdigest()))
        with patch.object(sync, 'cnb_releases', return_value=[]), patch.object(sync,'git') as push, \
                patch.object(sync,'current',side_effect=[(1,0,6)]*4+[(99,0,0)]), \
                patch.object(sync,'source',return_value=sha), patch.object(sync,'fetch',return_value=files), \
                patch.object(sync,'api', side_effect=handle), patch.object(sync,'upload',side_effect=upload), \
                patch.object(sync,'request',side_effect=lambda url:files[url.split('/')[-1]]) as read:
            with patch('builtins.print'):
                sync.mirror(row,sha)
            self.assertEqual(read.call_count,6)

    def test_draft_mismatch_stops_before_upload(self):
        tag = 'v99.0.0'
        draft = dict(tag_name=tag, id=101, draft=True, assets=[
            dict(name='update.json', size=len(self.files['update.json']), hash_algo='sha256', hash_value='0'*64)])
        with patch.object(sync, 'cnb_releases', return_value=[draft]), patch.object(sync, 'git'), \
                patch.object(sync, 'current', return_value=(1,0,6)), patch.object(sync, 'source'), \
                patch.object(sync, 'fetch', return_value=self.files), patch.object(sync, 'api', return_value=draft), \
                patch.object(sync, 'upload') as upload:
            with self.assertRaisesRegex(ValueError, 'existing draft attachment'):
                sync.mirror(dict(tag_name=tag), 'a'*40)
            upload.assert_not_called()

    def test_competing_run_cannot_trigger_a_second_draft(self):
        tag = 'v99.0.0'
        draft = dict(tag_name=tag, id=42, draft=True)
        public = dict(draft, draft=False)
        for states in [ [[], [public]], [[], [], [public]], [[], [], [draft]],
                        [[draft], [dict(draft,id=43)]] ]:
            with self.subTest(states=states), patch.object(sync, 'cnb_releases', side_effect=states), \
                    patch.object(sync, 'current', return_value=(1,0,6)), patch.object(sync, 'source') as source, \
                    patch.object(sync, 'fetch', return_value=self.files), patch.object(sync, 'git') as push, \
                    patch.object(sync, 'api') as api:
                with self.assertRaisesRegex(ValueError, 'not overwrite|release changed'):
                    sync.mirror(dict(tag_name=tag), 'a'*40)
                if len(states) == 2:
                    source.assert_not_called()
                    push.assert_not_called()
                api.assert_not_called()

    def test_upload_rechecks_slot_at_each_step(self):
        draft = dict(id=7, tag_name='v99.0.0', draft=True, assets=[])
        taken = dict(draft, assets=[dict(name='probe.txt')])
        ticket = dict(upload_url='https://asset.cnb.cool/upload',
                      verify_url=sync.API + '/7/asset-upload-confirmation/test')
        for answers, expected_writes in [
            ([taken], 0),
            ([dict(draft, draft=False)], 0),
            ([dict(draft, tag_name='v99.0.1')], 0),
            ([draft, ticket, taken], 0),
            ([draft, ticket, draft, taken], 1),
            ([draft, ticket, draft, dict(draft, draft=False)], 1)
        ]:
            with self.subTest(answers=answers), patch.object(sync,'api',side_effect=answers), \
                    patch.object(sync,'request') as write, self.assertRaises(ValueError):
                try:
                    sync.upload(draft, 'probe.txt', b'new')
                finally:
                    self.assertEqual(write.call_count, expected_writes)
        with patch.object(sync, 'api', side_effect=[draft, ticket, draft, draft]) as api, \
                patch.object(sync, 'request') as write:
            sync.upload(draft, 'probe.txt', b'new')
            self.assertIs(api.call_args_list[1].args[2]['overwrite'], False)
            self.assertEqual(write.call_count, 2)
            write.assert_called_with(ticket['verify_url'], 'POST', private=True)

    def test_committed_baseline_shape(self):
        b = json.loads(sync.BASELINE.read_text(encoding='utf-8'))
        self.assertTrue(b['releases'].keys() <= b['tags'].keys())
        self.assertIn('v1.0.6', b['releases'])
        for tag, ref in b['tags'].items():
            self.assertRegex(ref, r'^[0-9a-f]{40}$')
        for row in b['releases'].values():
            self.assertGreaterEqual(len(row['files']), 6)
            for asset_id, size, digest in row['files'].values():
                self.assertGreater(asset_id, 0)
                self.assertGreater(size, 0)
                self.assertRegex(digest, r'^[0-9a-f]{64}$')

    def test_mirror_notes_use_domestic_attachments(self):
        gh = sync.PROJECT
        tag = 'v1.0.6'
        body = f'{gh}/releases/download/{tag}/update.json {gh}/blob/{tag}/INSTALL.md {gh}/issues'
        result = sync.domestic_notes(body,tag)
        self.assertEqual(result, f'{sync.PUBLIC}/download/{tag}/update.json '
                         f'https://cnb.cool/{sync.CN}/-/blob/{tag}/INSTALL.md {gh}/issues')
        self.assertEqual(result,sync.domestic_notes(result,tag))

    def test_credential_scope(self):
        for url in ['https://other.invalid/',sync.API+'.invalid',sync.API.replace('https://','http://')]:
            with self.assertRaises(ValueError):
                sync.request(url,private=True)


if __name__=='__main__':
    unittest.main()
