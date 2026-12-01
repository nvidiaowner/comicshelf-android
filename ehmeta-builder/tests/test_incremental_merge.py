import hashlib
from contextlib import closing
import json
from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile
import unittest
import zipfile


SCRIPT = Path(__file__).resolve().parents[1] / 'incremental' / 'merge_and_pack.py'


class IncrementalMergeTest(unittest.TestCase):
    def test_namespace_records_preserve_ids_and_make_an_importable_package(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            base = root / 'base.db'
            with closing(sqlite3.connect(base)) as db:
                db.executescript('''
                    CREATE TABLE gallery(gid INTEGER PRIMARY KEY, token TEXT, category TEXT,
                        posted INTEGER, rating REAL, filesize INTEGER, expunged INTEGER);
                    CREATE TABLE title(gid INTEGER, text TEXT, PRIMARY KEY(gid,text));
                    CREATE TABLE tag(rid INTEGER PRIMARY KEY, ns TEXT, name TEXT, name_zh TEXT, cnt INTEGER);
                    CREATE TABLE gt(gid INTEGER, rid INTEGER, PRIMARY KEY(gid,rid));
                    CREATE TABLE replaced(old_gid INTEGER, new_gid INTEGER);
                    INSERT INTO gallery VALUES(1,'old','Manga',1,4,100,1);
                    INSERT INTO title VALUES(1,'old alias');
                    INSERT INTO tag VALUES(7,'female','glasses','眼镜',1);
                    INSERT INTO tag VALUES(553,'male','glasses','眼镜',0);
                    INSERT INTO gt VALUES(1,7);
                ''')
                db.commit()
            template = root / 'base.zip'
            with zipfile.ZipFile(template, 'w') as z:
                z.writestr('meta.json', json.dumps({'format': 'ehmeta/1', 'db_sha256': 'old',
                    'sources': {'incremental': {'records': 123}}}))
            records = root / 'records.jsonl'
            records.write_text(json.dumps({'gid': 2, 'token': 'new', 'category': 'Manga',
                'posted': None, 'title': 'new title', 'title_jpn': 'new alias',
                'tags': {'male': ['glasses'], 'female': ['glasses'], 'artist': ['new artist']}}), encoding='utf-8')
            out = root / 'out'
            command = [sys.executable, "-X", "utf8", str(SCRIPT), '--base-db', str(base), '--base-zip', str(template),
                '--records', str(records), '--output-dir', str(out), '--report', str(out / 'report.txt'),
                '--source-key', 'local-patch']
            for _ in range(2):
                result = subprocess.run(command, capture_output=True, text=True, encoding='utf-8')
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
                with closing(sqlite3.connect(out / 'ehmeta.db')) as db:
                    self.assertEqual(db.execute('SELECT rid,ns,cnt FROM tag WHERE name=? ORDER BY rid', ('glasses',)).fetchall(),
                                     [(7, 'female', 2), (553, 'male', 1)])
                    self.assertEqual(db.execute('SELECT COUNT(*) FROM gt').fetchone()[0], 4)
                    self.assertIsNone(db.execute('SELECT posted FROM gallery WHERE gid=2').fetchone()[0])
                    self.assertEqual(db.execute('SELECT text FROM title WHERE gid=1').fetchone()[0], 'old alias')
                    self.assertEqual(db.execute('SELECT expunged FROM gallery WHERE gid=1').fetchone()[0], 1)
                with zipfile.ZipFile(out / 'ehmeta.db.zip') as z:
                    meta = json.loads(z.read('meta.json'))
                    self.assertEqual(meta['db_sha256'], hashlib.sha256(z.read('ehmeta.db')).hexdigest())
                    self.assertEqual(meta['sources']['incremental'], {'records': 123})
                    self.assertEqual(meta['sources']['local-patch']['records'], 1)
                    self.assertEqual(meta['counts']['tag_zh'], 2)
            with closing(sqlite3.connect(base)) as db:
                self.assertEqual(db.execute('SELECT COUNT(*) FROM gallery').fetchone()[0], 1)


if __name__ == '__main__':
    unittest.main()
