"""Offline release gates. All files and failure conditions are synthetic."""
from hashlib import sha256
import sys
from pathlib import Path
import json
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'scripts'))
import cnb_mirror as sync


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
            self.assertEqual([r['tag_name'] for r in sync.published((1,0,6))],['v1.0.9','v1.0.10'])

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
