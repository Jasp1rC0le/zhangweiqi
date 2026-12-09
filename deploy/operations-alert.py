#!/usr/bin/env python3
"""Report changes in local health, backup and AI quota state to the configured operator."""

import argparse
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation
from email.message import EmailMessage
from http.client import HTTPSConnection, HTTPException
import json
import os
from pathlib import Path
import shutil
import smtplib
import ssl
import subprocess
import tempfile
from urllib.request import urlopen
from zoneinfo import ZoneInfo


LABELS = {
    "application": "应用就绪检查失败",
    "disk": "磁盘可用空间低于 2 GiB",
    "backup-stale": "最近 30 小时没有成功备份",
    "backup-failed": "备份任务执行失败",
    "ai-deepseek": "DeepSeek API 余额用完，请到官方平台充值",
    "ai-kimi": "Kimi API 余额用完，请到官方平台充值",
    "ai-glm": "智谱 GLM API 返回余额不足，请核对账户并充值",
    "ai-day-limit": "本站 AI 日预算已用完，北京时间明日恢复",
    "ai-month-limit": "本站 AI 月预算已用完，下月恢复或由管理员调整预算",
}
QUOTA_KEYS = {"ai-deepseek", "ai-kimi", "ai-glm", "ai-day-limit", "ai-month-limit"}
QUOTA_INTERVAL = 300
RECOVERY_LABELS = {
    "ai-deepseek": "DeepSeek API 余额可用",
    "ai-kimi": "Kimi API 余额可用",
    "ai-glm": "智谱 GLM API 已恢复调用",
    "ai-day-limit": "本站 AI 日预算可用",
    "ai-month-limit": "本站 AI 月预算可用",
}


def observe(now, backup_marker=Path("/var/backups/campthink/last-success.json")):
    failures = set()
    try:
        with urlopen("http://127.0.0.1:8080/api/health/ready", timeout=6) as response:
            body = json.loads(response.read(2048))
            if response.status != 200 or not isinstance(body, dict) or body.get("status") != "READY":
                failures.add("application")
    except (OSError, ValueError):
        failures.add("application")

    if shutil.disk_usage("/").free < 2 * 1024**3:
        failures.add("disk")

    try:
        last = datetime.fromisoformat(json.loads(backup_marker.read_text())["at"])
        age = (now - last).total_seconds()
        if age < -300 or age >= 30 * 3600:
            failures.add("backup-stale")
    except (OSError, KeyError, ValueError, TypeError):
        failures.add("backup-stale")

    try:
        result = subprocess.run(
            ["systemctl", "show", "campthink-backup.service", "--property=Result", "--value"],
            capture_output=True, text=True, check=False, timeout=6,
        )
        if result.returncode or result.stdout.strip() != "success":
            failures.add("backup-failed")
    except (OSError, subprocess.TimeoutExpired):
        failures.add("backup-failed")
    return failures


def api_balance(host, path, key):
    connection = HTTPSConnection(host, timeout=4, context=ssl.create_default_context())
    try:
        connection.request("GET", path, headers={"Authorization": "Bearer " + key, "Accept": "application/json"})
        with connection.getresponse() as response:
            if response.status == 200:
                body = response.read(8193)
                result = json.loads(body) if len(body) <= 8192 else None
                if isinstance(result, dict):
                    return result
    except (OSError, HTTPException, ValueError):
        pass
    finally:
        connection.close()
    return {}


def balance_flag(provider, payload):
    if provider == "deepseek":
        available = payload.get("is_available")
        return not available if isinstance(available, bool) else None
    data = payload.get("data")
    if payload.get("status") is not True or type(payload.get("code")) is not int or payload["code"] != 0:
        return None
    balance = finite_money(data.get("available_balance")) if isinstance(data, dict) else None
    return balance <= 0 if balance is not None else None


def finite_money(value):
    try:
        amount = Decimal(str(value))
    except InvalidOperation:
        return None
    return amount if amount.is_finite() else None


def runtime_ai_settings():
    pid = subprocess.check_output(
        ["systemctl", "show", "campus-ai.service", "--property=MainPID", "--value"], timeout=4, text=True
    ).strip()
    if not pid.isdecimal() or pid == "0":
        return {}
    # Use the current application credentials in memory. Never copy them to disk or to child-process arguments.
    keys = {"DEEPSEEK_API_KEY", "KIMI_API_KEY", "GLM_API_KEY", "DEEPSEEK_BASE_URL", "KIMI_BASE_URL",
            "GLM_BASE_URL", "AI_BUDGET_ENABLED", "AI_PLATFORM_DAILY_CNY", "AI_PLATFORM_MONTHLY_CNY"}
    settings = {}
    for entry in Path("/proc", pid, "environ").read_bytes().split(b"\0"):
        key, _, value = entry.partition(b"=")
        name = key.decode(errors="ignore")
        if name in keys:
            settings[name] = value.decode(errors="ignore").strip()
    return settings


def read_quota_ledger(day):
    date, month = day.isoformat(), day.isoformat()[:7]
    result = subprocess.run(
        ["mysql", "--no-defaults", "--protocol=SOCKET", "--user=root", "--database=campus_ai",
         "--batch", "--skip-column-names"],
        input=f"""START TRANSACTION READ ONLY;
SELECT period_key, charged_cny FROM ai_spend_buckets WHERE period_key IN ('D:{date}','M:{month}');
SELECT 'glm', state FROM ai_provider_attempts
WHERE provider='glm' AND usage_date >= DATE_SUB('{date}',INTERVAL 60 DAY)
  AND state IN ('BALANCE_DENIED','COMPLETE','UNKNOWN') AND finished_at IS NOT NULL
ORDER BY finished_at DESC, CASE state WHEN 'BALANCE_DENIED' THEN 0 ELSE 1 END, id DESC LIMIT 1;
ROLLBACK;""",
        capture_output=True, text=True, timeout=6, check=True,
    )
    return dict(line.split("\t", 1) for line in result.stdout.splitlines() if "\t" in line)


def observe_quota(now):
    try:
        settings = runtime_ai_settings()
    except (OSError, subprocess.SubprocessError):
        return {}
    checks = {}
    for provider, host, base_path, path in (
        ("deepseek", "api.deepseek.com", "", "/user/balance"),
        ("kimi", "api.moonshot.cn", "/v1", "/v1/users/me/balance"),
    ):
        key = settings.get(provider.upper() + "_API_KEY")
        origin = "https://" + host + base_path
        configured = settings.get(provider.upper() + "_BASE_URL") or origin
        if key and configured.rstrip("/") == origin:
            checks["ai-" + provider] = balance_flag(provider, api_balance(host, path, key))
    if settings.get("AI_BUDGET_ENABLED", "").lower() != "true":
        return checks
    day = now.astimezone(ZoneInfo("Asia/Shanghai")).date()
    try:
        ledger = read_quota_ledger(day)
    except (OSError, subprocess.SubprocessError):
        return checks
    if settings.get("GLM_API_KEY") and ledger.get("glm") in ("BALANCE_DENIED", "COMPLETE", "UNKNOWN"):
        checks["ai-glm"] = ledger["glm"] == "BALANCE_DENIED"
    for alert, period, setting, default in (
        ("ai-day-limit", "D:" + day.isoformat(), "AI_PLATFORM_DAILY_CNY", "10"),
        ("ai-month-limit", "M:" + day.isoformat()[:7], "AI_PLATFORM_MONTHLY_CNY", "200"),
    ):
        used, limit = finite_money(ledger.get(period, "0")), finite_money(settings.get(setting, default))
        if used is not None and limit is not None and limit > 0:
            checks[alert] = used >= limit
    return checks


def send_alert(failures, recovered, now, env):
    sender = env.get("SMTP_FROM") or env["SMTP_USERNAME"]
    message = EmailMessage()
    message["From"] = sender
    message["To"] = env["OPS_ALERT_TO"]
    message["Subject"] = "Campthink 运维告警" if failures else "Campthink 故障恢复"
    lines = [f"检查时间 {now.astimezone().isoformat(timespec='seconds')}"]
    lines += [f"当前故障 · {LABELS[item]}" for item in sorted(failures)]
    lines += [f"已恢复 · {RECOVERY_LABELS.get(item, LABELS[item])}" for item in sorted(recovered)]
    message.set_content("\n".join(lines) + "\n")
    host, port = env["SMTP_HOST"], int(env.get("SMTP_PORT", "465"))
    username, password = env.get("SMTP_USERNAME"), env.get("SMTP_PASSWORD")
    if env.get("SMTP_SSL", "true").lower() == "true":
        connection = smtplib.SMTP_SSL(host, port, timeout=8, context=ssl.create_default_context())
    elif host in ("localhost", "127.0.0.1", "::1") and not (username or password):
        # Plain SMTP is supported only for the isolated fixture.
        connection = smtplib.SMTP(host, port, timeout=8)
    else:
        raise ValueError("SMTP TLS is required")
    with connection as smtp:
        if username and password:
            smtp.login(username, password)
        smtp.send_message(message)


def read_state(path):
    try:
        return json.loads(path.read_text())
    except FileNotFoundError:
        return {}


def save_state(path, state):
    with tempfile.NamedTemporaryFile(mode="w", dir=path.parent, delete=False) as output:
        temporary = Path(output.name)
        try:
            json.dump(state, output, sort_keys=True)
            output.flush()
            os.fsync(output.fileno())
            temporary.replace(path)
        finally:
            temporary.unlink(missing_ok=True)


def evaluate(path, failures, now, deliver, quota_probe=None):
    state = read_state(path)
    notified = set(state.get("notified", []))
    consecutive = int(state.get("applicationChecks", 0)) + 1 if "application" in failures else 0
    current = set(failures)
    if quota_probe is not None:
        quota = set(state.get("quotaFaults", [])) & QUOTA_KEYS
        if now.timestamp() >= state.get("quotaCheckedAt", 0) + QUOTA_INTERVAL:
            for name, exhausted in quota_probe(now).items():
                if name not in QUOTA_KEYS or exhausted is None:
                    continue
                if exhausted:
                    quota.add(name)
                else:
                    quota.discard(name)
            state.update(quotaFaults=sorted(quota), quotaCheckedAt=now.timestamp())
        current.update(quota)
    if 0 < consecutive < 2 and "application" not in notified:
        current.discard("application")
    state["applicationChecks"] = min(consecutive, 2)
    failed = False
    if notified != current and now.timestamp() >= state.get("retryAfter", 0):
        try:
            deliver(current, notified - current, now)
        except (OSError, KeyError, ValueError, smtplib.SMTPException):
            state["retryAfter"] = now.timestamp() + 300
            failed = True
        else:
            state["notified"] = sorted(current)
            state.pop("retryAfter", None)
    save_state(path, state)
    return failed


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--probe", action="store_true")
    args = parser.parse_args()
    now = datetime.now(timezone.utc)
    faults = observe(now)
    if args.probe:
        print(json.dumps({"faults": sorted(faults), "quota": observe_quota(now)}))
        return
    state = Path(os.environ["STATE_DIRECTORY"]) / "incident.json"
    if evaluate(state, faults, now, lambda *event: send_alert(*event, os.environ), observe_quota):
        raise SystemExit("运维通知发送失败，已保留待重试状态")


if __name__ == "__main__":
    main()
