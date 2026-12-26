import base64
import importlib.util
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch, Mock
import relay

class QueueTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.path=str(Path(self.temp.name)/'sms.db')
        self.db=relay.connect(self.path)
        self.sender=base64.b64encode('10690000'.encode()).decode()
        self.body=base64.b64encode('中文测试\n第二行'.encode()).decode()
    def tearDown(self):
        self.db.close(); self.temp.cleanup()
    def test_replay_is_ignored_and_survives_reopen(self):
        self.assertTrue(relay.enqueue(self.db,'a'*64,self.sender,self.body,'1'))
        self.db.close(); self.db=relay.connect(self.path)
        self.assertFalse(relay.enqueue(self.db,'a'*64,self.sender,self.body,'1'))
        self.assertEqual(self.db.execute('SELECT body,state FROM sms').fetchone(),('中文测试\n第二行','pending'))
    def test_different_message_ids_are_preserved(self):
        for mid in ['a'*64,'b'*64]: relay.enqueue(self.db,mid,self.sender,self.body,'1')
        self.assertEqual(self.db.execute('SELECT count(*) FROM sms').fetchone()[0],2)
    def test_invalid_input_never_enters_queue(self):
        for mid,sender,body in [('bad',self.sender,self.body),('a'*64,'!',self.body),('a'*64,self.sender,'')]:
            with self.assertRaises(ValueError): relay.enqueue(self.db,mid,sender,body,'1')
        self.assertEqual(self.db.execute('SELECT count(*) FROM sms').fetchone()[0],0)
    def test_offline_client_keeps_message_pending(self):
        relay.enqueue(self.db,'a'*64,self.sender,self.body,'1')
        with patch.object(relay.subprocess,'run',return_value=Mock(stdout='No objects found.')),patch.object(relay,'Manager') as manager:
            relay.dispatch({'destination':'iphone','asterisk_config':'test'},self.db)
            manager.assert_not_called()
        self.assertEqual(self.db.execute('SELECT state,attempts FROM sms').fetchone(),('pending',0))
    def test_handoff_is_not_labelled_delivered(self):
        relay.enqueue(self.db,'a'*64,self.sender,self.body,'1')
        config={'destination':'iphone','asterisk_config':'test','domain':'example.test'}
        with patch.object(relay.subprocess,'run',return_value=Mock(stdout='Contact: iphone/sip:iphone@127.0.0.1')),patch.object(relay,'Manager') as manager:
            manager.return_value.action.return_value={'Response':'Success'}
            relay.dispatch(config,self.db)
            message=manager.return_value.action.call_args.args[0]
            self.assertEqual(base64.b64decode(message['Base64Body']).decode(),'中文测试\n第二行')
            self.assertEqual(message['From'],'sip:10690000@example.test')
        self.assertEqual(self.db.execute('SELECT state FROM sms').fetchone()[0],'submitted')

    def test_ami_failure_retains_pending_with_retry_deadline(self):
        relay.enqueue(self.db,'a'*64,self.sender,self.body,'1')
        config={'destination':'iphone','asterisk_config':'test','domain':'example.test'}
        with patch.object(relay.subprocess,'run',return_value=Mock(stdout='Contact: iphone/sip:iphone@127.0.0.1')),patch.object(relay,'Manager') as manager:
            manager.return_value.action.return_value={'Response':'Error'}
            relay.dispatch(config,self.db)
        state,attempts,deadline=self.db.execute('SELECT state,attempts,next FROM sms').fetchone()
        self.assertEqual((state,attempts),('pending',1))
        self.assertGreater(deadline,relay.time.time())

    def test_secure_contact_is_eligible_for_dispatch(self):
        relay.enqueue(self.db,'a'*64,self.sender,self.body,'1')
        config={'destination':'iphone','asterisk_config':'test','domain':'example.test'}
        with patch.object(relay.subprocess,'run',return_value=Mock(stdout='Contact: iphone/sips:iphone@127.0.0.1:5061')),patch.object(relay,'Manager') as manager:
            manager.return_value.action.return_value={'Response':'Success'}
            relay.dispatch(config,self.db)
            manager.return_value.action.assert_called_once()
        self.assertEqual(self.db.execute('SELECT state FROM sms').fetchone()[0],'submitted')

    def test_explicit_route(self):
        relay.enqueue(self.db,'b'*64,self.sender,self.body,'1')
        config=dict(destination='iphone',domain='example.test',route_config='test')
        route=Mock()
        route.lookup.side_effect=[None,'sip:iphone@192.0.2.1;transport=TLS']
        with patch.dict('sys.modules',relay_route=route), patch.object(relay,'Manager') as manager:
            relay.dispatch(config,self.db)
            manager.assert_not_called()
            manager.return_value.action.return_value={'Response':'Success'}
            relay.dispatch(config,self.db)
            manager.return_value.action.assert_called_once()
            self.assertEqual(manager.return_value.action.call_args.args[0]['Destination'],
                             'pjsip:iphone/sip:iphone@192.0.2.1;transport=TLS')

if __name__=='__main__': unittest.main()
