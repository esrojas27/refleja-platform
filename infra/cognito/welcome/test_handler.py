import copy
import importlib.util
import os
import pathlib
import shutil
import tempfile
import unittest
from unittest.mock import patch

HERE = pathlib.Path(__file__).parent
REPO = HERE.parents[2]


class WelcomeTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        directory = pathlib.Path(cls.temp.name)
        shutil.copy(HERE / "handler.py", directory / "handler.py")
        shutil.copy(REPO / "apps/api/src/main/resources/mail/welcome.html.tftpl", directory / "welcome.html.tftpl")
        shutil.copy(HERE.parent / "invitation.html.tftpl", directory / "invitation.html.tftpl")
        spec = importlib.util.spec_from_file_location("welcome_test_handler", directory / "handler.py")
        cls.module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.module)

    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()

    def render(self, metadata):
        event = {"triggerSource": "CustomMessage_AdminCreateUser", "request": {
            "usernameParameter": "{USER}", "codeParameter": "{CODE}", "clientMetadata": metadata}, "response": {}}
        with patch.dict(os.environ, {"ASSETS_BASE": "https://reflejati.com/email/welcome-v1", "PORTAL_URL": "https://reflejati.com",
                                     "LOGO_BASE": "https://logos.example.test", "ALLOWED_PORTAL_ORIGINS": '["https://reflejati.com", "http://localhost:3000"]'}):
            return self.module.handler(event, None)["response"]["emailMessage"]

    def test_two_organizations_have_isolated_logos_and_shared_refleja_style(self):
        for organization in ["01900000-0000-7000-8000-000000000001", "01900000-0000-7000-8000-000000000002"]:
            key = "logos/" + organization + "/01900000-0000-7000-8000-000000000003.png"
            message = self.render({"organizationId": organization, "organizationLogoKey": key, "organizationName": 'Empresa <A> & "Equipo"', "recipientName": "Ana <script>x</script> ${invitation_url}"})
            self.assertIn("https://logos.example.test/" + key, message)
            self.assertIn("Empresa &lt;A&gt; &amp; &quot;Equipo&quot;", message)
            self.assertIn("Ana &lt;script&gt;x&lt;/script&gt; ${invitation_url}", message)
            self.assertIn(">{CODE}</code>", message)
            self.assertIn("{USER}", message)
            self.assertIn("#c7f0fa", message)
            self.assertNotIn("UFINET", message)
            self.assertNotIn("Movemos fibras", message)
            self.assertLess(len(message), 19000)

    def test_no_logo_and_cross_organization_keys_use_only_refleja(self):
        for metadata in [{}, {"organizationId": "bad", "organizationLogoKey": "https://evil.example/logo.png"},
                         {"organizationId": "01900000-0000-7000-8000-000000000001", "organizationLogoKey": "logos/01900000-0000-7000-8000-000000000002/01900000-0000-7000-8000-000000000003.png"}]:
            message = self.render(metadata)
            self.assertIn("/refleja.png", message)
            self.assertNotIn("logos.example.test/", message)
            self.assertNotIn("evil.example", message)
            self.assertNotIn("UFINET", message)

    def test_password_recovery_and_other_security_messages_are_unchanged(self):
        for trigger in ["CustomMessage_ForgotPassword", "CustomMessage_Authentication", "CustomMessage_SignUp"]:
            event = {"triggerSource": trigger, "request": {}, "response": {"emailMessage": "original"}}
            self.assertEqual(self.module.handler(copy.deepcopy(event), None), event)

    def test_local_access_link_keeps_images_public_and_unknown_origins_are_rejected(self):
        local = self.render({"portalOrigin": "http://localhost:3000"})
        self.assertIn('href="http://localhost:3000/invitations"', local)
        self.assertIn('src="https://reflejati.com/email/welcome-v1/laptop.png"', local)
        foreign = self.render({"portalOrigin": "https://evil.example.test"})
        self.assertIn('href="https://reflejati.com/invitations"', foreign)
        self.assertNotIn("evil.example.test", foreign)


if __name__ == "__main__":
    unittest.main()
