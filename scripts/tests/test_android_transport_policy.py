"""The APK must refuse plaintext transport even if a future caller forgets its URL guard."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

MAIN = Path(__file__).resolve().parents[2] / 'native/app/src/main'

class TransportPolicyTest(unittest.TestCase):
    def test_release_policy_forbids_cleartext(self):
        policy = ET.parse(MAIN / 'res/xml/network_security_config.xml')
        self.assertEqual('false', policy.find('base-config').get('cleartextTrafficPermitted'))
        self.assertFalse(any(node.get('cleartextTrafficPermitted') == 'true' for node in policy.iter()))
        manifest = ET.parse(MAIN / 'AndroidManifest.xml')
        self.assertEqual('false', manifest.find('application').get('{http://schemas.android.com/apk/res/android}usesCleartextTraffic'))
