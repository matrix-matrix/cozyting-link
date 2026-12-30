import hashlib
from pathlib import Path
import sys
import unittest

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"scripts"))
import stage_link_release as release


class UploadTest(unittest.TestCase):
    def test_pacing_after_a_pause(self):
        sent=[]
        now=[0.0]
        def delay(t):
            now[0]+=t
        def write(data):
            sent.append(now[0])
            if len(sent)==2:
                delay(1)
        release.copy_paced(bytes(6*16384),write,256,lambda:now[0],delay)
        self.assertEqual(len(sent),6)
        self.assertGreaterEqual(min(b-a for a,b in zip(sent,sent[1:])),.0625)
        self.assertGreaterEqual(now[0],6/16)

    def test_draft_preserves_history_and_resumes(self):
        d=dict(tag_name="v1.1.3",draft=True,prerelease=False,id=72,assets=[],target_commitish="a"*40)
        files={"p":b"foo","q":b"bar"}
        sent=[]
        def send(name,data):
            item=dict(name=name,state="uploaded",size=len(data),digest="sha256:"+hashlib.sha256(data).hexdigest())
            d['assets'].append(item)
            sent.append(name)
            return item
        def run():
            release.stage("v1.1.3",72,"a"*40,files,lambda:d,send)
        run()
        run()
        self.assertEqual(sent,["p","q"])
        d["draft"]=False
        with self.assertRaises(ValueError):
            run()
        d["draft"]=True
        d["assets"][0]["digest"]="different"
        with self.assertRaises(ValueError):
            run()
        self.assertEqual(sent,["p","q"])

    def test_mismatched_draft_and_unknown_write(self):
        d=dict(tag_name="v1.1.3",draft=True,prerelease=False,id=72,assets=[],target_commitish="a"*40)
        calls=[]
        def fail(*a):
            calls.append(1)
            raise TimeoutError()
        for key,value in [("id",73),("target_commitish","b"*40),("prerelease",True),("tag_name","v1.1.2")]:
            with self.assertRaises(ValueError):
                release.stage("v1.1.3",72,"a"*40,{"a":b"data"},lambda:{**d,key:value},fail)
        with self.assertRaises(TimeoutError):
            release.stage("v1.1.3",72,"a"*40,{"a":b"data"},lambda:d,fail)
        self.assertEqual(calls,[1])


if __name__=="__main__":
    unittest.main()
