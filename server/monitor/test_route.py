import unittest
from unittest.mock import Mock, patch

from relay_route import Ami, select_uri


class RouteTests(unittest.TestCase):
    def setUp(self):
        self.phone = dict(Endpoint='iphone', Status='Reachable', ExpirationTime='200',
                          UserAgent='Softphone', Uri='sip:iphone@192.0.2.1:5678;transport=TLS;rinstance=abc')
        self.push = dict(self.phone, UserAgent='Acrobits SIPIS', ExpirationTime='300',
                         Uri='sips:iphone@192.0.2.2:5678')

    def test_coexistence(self):
        for pair in ([self.phone, self.push], [self.push, self.phone]):
            self.assertEqual(select_uri(pair, 'iphone', 100), self.phone['Uri'])

    def test_fallback(self):
        for bad in (dict(Status='Unreachable'), dict(ExpirationTime='100'),
                    dict(Endpoint='gateway'), dict(Uri=self.phone['Uri'] + '&PJSIP/other')):
            self.assertEqual(select_uri([dict(self.phone, **bad), self.push], 'iphone', 100), self.push['Uri'])
        self.assertIsNone(select_uri([self.phone, self.push], 'iphone', 301))

    def test_empty_contacts_only(self):
        client = Ami.__new__(Ami)
        client.sock = Mock()
        with patch('relay_route.secrets.token_hex', return_value='a'):
            frame = dict(ActionID='a', Response='Error', Message='No Contacts found')
            client.frame = Mock(return_value=frame)
            self.assertEqual(client.action('PJSIPShowContacts'), [])
            frame['Message'] = 'Permission denied'
            with self.assertRaises(ConnectionError):
                client.action('PJSIPShowContacts')
