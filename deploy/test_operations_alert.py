from datetime import datetime, timedelta, timezone
from importlib.util import spec_from_file_location, module_from_spec
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

spec = spec_from_file_location("operations_alert", Path(__file__).with_name("operations-alert.py"))
ops = module_from_spec(spec)
spec.loader.exec_module(ops)


class QuotaAlertTest(unittest.TestCase):
    now = datetime(2026, 11, 16, 4, tzinfo=timezone.utc)

    def test_only_valid_balance_observations_trigger_recharge(self):
        self.assertTrue(ops.balance_flag("deepseek", {"is_available": False}))
        self.assertFalse(ops.balance_flag("deepseek", {"is_available": True}))
        self.assertIsNone(ops.balance_flag("deepseek", {"is_available": "false"}))
        for amount, expected in [(0, True), (-0.1, True), (0.001, False), ("NaN", None)]:
            self.assertIs(ops.balance_flag("kimi", {"status": True, "code": 0, "data": {"available_balance": amount}}), expected)
        self.assertIsNone(ops.balance_flag("kimi", {"status": False, "code": 429, "data": {"available_balance": 0}}))

    def test_upstream_balance_and_website_caps_have_separate_faults(self):
        settings = {"DEEPSEEK_API_KEY": "synthetic", "DEEPSEEK_BASE_URL": "https://other-host.invalid",
                    "KIMI_API_KEY": "synthetic", "GLM_API_KEY": "synthetic",
                    "AI_BUDGET_ENABLED": "true", "AI_PLATFORM_DAILY_CNY": "5"}
        with patch.object(ops, "runtime_ai_settings", return_value=settings), \
             patch.object(ops, "api_balance", return_value={"status": True, "code": 0, "data": {"available_balance": 1}}) as provider, \
             patch.object(ops, "read_quota_ledger", return_value={"D:2026-11-16": "5", "M:2026-11": "8", "glm": "BALANCE_DENIED"}):
            checks = ops.observe_quota(self.now)
        provider.assert_called_once_with("api.moonshot.cn", "/v1/users/me/balance", "synthetic")
        self.assertEqual(checks, {"ai-kimi": False, "ai-glm": True, "ai-day-limit": True, "ai-month-limit": False})
        self.assertNotIn("充值", ops.LABELS["ai-day-limit"])

    def test_quota_notification_is_deduplicated_and_unknown_does_not_fake_recovery(self):
        observe = Mock(side_effect=({"ai-kimi": True}, {"ai-kimi": None}, {"ai-kimi": False}))
        deliver = Mock()
        with tempfile.TemporaryDirectory() as directory:
            state = Path(directory) / "incident.json"
            for offset in (0, 60, 300, 600):
                ops.evaluate(state, set(), self.now + timedelta(seconds=offset), deliver, observe)
            self.assertEqual(ops.read_state(state)["quotaFaults"], [])
        self.assertEqual(observe.call_count, 3)
        self.assertEqual(deliver.call_count, 2)
        self.assertEqual(deliver.call_args_list[0].args[:2], ({"ai-kimi"}, set()))
        self.assertEqual(deliver.call_args_list[1].args[:2], (set(), {"ai-kimi"}))

    def test_network_failure_or_redirect_is_not_recharge_evidence(self):
        with patch.object(ops, "HTTPSConnection") as http:
            connection = http.return_value
            response = connection.getresponse.return_value.__enter__.return_value
            response.status = 302
            self.assertEqual(ops.api_balance("api.moonshot.cn", "/v1/users/me/balance", "synthetic"), {})
            http.assert_called_once()
            connection.request.assert_called_once()
            connection.close.assert_called_once()
        self.assertIsNone(ops.balance_flag("kimi", {}))


if __name__ == "__main__":
    unittest.main()
