"""Exercise the BFF mapping, snapshot and write allowlist without a real bridge."""
import json
import runpy
from pathlib import Path
from unittest import TestCase, main

ROOT = Path(__file__).resolve().parents[1]
server = runpy.run_path(str(ROOT / 'r2s-bff/server.py'))
Home, Error = server['Home'], server['Error']


class OfflineTest(TestCase):
    def setUp(self):
        self.config = json.loads((ROOT / 'config/devices.example.json').read_text())
        self.state = dict.fromkeys(self.config['devices'], False)
        with self.assertRaises(ValueError):
            Home(self.config, self.bridge)
        for k, v in self.config['devices'].items():
            v['bridgeId'] = k
        self.home = Home(self.config, self.bridge)

    def bridge(self, method, path, data=None):
        if path == '/environment':
            return {}
        if method == 'GET':
            return {'on': self.state[path.split('/')[-1]]}
        self.assertEqual((method, path), ('POST', '/batch'))
        for key in data['devices']:
            self.state[key] = data['on']
        return dict(accepted=True, ok=data['devices'], total=len(data['devices']))

    def test_restore(self):
        self.assertEqual(len(self.home.run('/api/state', {})[1]['devices']), 10)
        status, result = self.home.run('/api/scene/movie', {})
        self.assertEqual(status, 200)
        self.assertFalse(result['physicalConfirmed'])
        self.assertEqual(self.state, self.config['scenes']['movie'])
        self.home.next_write = 0
        self.assertEqual(self.home.run('/api/restore', {})[0], 200)
        self.assertFalse(any(self.state.values()))

    def test_reject(self):
        for path, body in [('/api/action', {'id': 'unknown', 'on': True}),
                           ('/api/appliance', {'command': 'rice'}),
                           ('/api/appliance', {'command': 'warm'}),
                           ('/api/scene/unknown', {}), ('/api/restore', {})]:
            with self.assertRaises(Error):
                self.home.run(path, body)
        self.assertFalse(any(self.state.values()))


if __name__ == '__main__':
    main()
