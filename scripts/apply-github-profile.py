#!/usr/bin/env python3
"""
Apply restrained, editorial GitHub profile & repository metadata for Jasp1rC0le.
Run with authenticated `gh` CLI:
  python3 scripts/apply-github-profile.py
"""
import base64
import json
import os
import subprocess
import sys

OWNER = "Jasp1rC0le"
MAIN_REPO = "zhangweiqi"

PROFILE_PAYLOAD = {
    "name": "张炜奇",
    "bio": "Building Campthink (campthink.cn). Java, Vue, AI systems.",
    "blog": "https://campthink.cn",
    "location": "Tianjin",
}

REPO_PAYLOAD = {
    "description": "Campthink: campus AI assistant, academic sync, and four-portal teaching attendance system (Spring Boot 4, Vue 3).",
    "homepage": "https://campthink.cn",
    "has_issues": True,
    "has_wiki": False,
}

REPO_TOPICS = {
    "names": [
        "campthink",
        "spring-boot",
        "vue3",
        "java",
        "vite",
        "mysql",
        "campus",
        "attendance",
        "rag",
    ]
}

PROFILE_README = """### 张炜奇

独立开发和维护 **[Campthink](https://campthink.cn)**，一套服务高校真实教学场景的校园 AI 助手与教学考勤系统。

平时主要写 Java（Spring Boot）、TypeScript / Vue 3 和 Python，关注软件的权限边界、数据可靠性与安静克制的界面设计。

#### 正在维护

- **[zhangweiqi (Campthink)](https://github.com/Jasp1rC0le/zhangweiqi)** — 面向天津中德应用技术大学的线上产品（[campthink.cn](https://campthink.cn)）。包含校园知识检索与多模型问答、学生端教务课表/考试/成绩同步，以及学生、教师、辅导员/书记、管理员四端分离的教学考勤与请假审批系统。

#### 常用栈

`Java 17` / `Spring Boot 4` / `MyBatis` / `MySQL 8` / `Vue 3` / `Vite` / `Caddy` / `Linux`
"""


def gh_api(endpoint, method="GET", body=None, allow_fail=False):
    cmd = ["gh", "api", endpoint, "--method", method, "-H", "Accept: application/vnd.github+json"]
    inp = None
    if body is not None:
        cmd.extend(["--input", "-"])
        inp = json.dumps(body, ensure_ascii=False)
    env = os.environ.copy()
    proc = subprocess.run(cmd, input=inp, text=True, capture_output=True, env=env)
    if proc.returncode != 0:
        if allow_fail:
            return None
        print(f"ERROR calling {method} {endpoint}:\n{proc.stderr}", file=sys.stderr)
        sys.exit(proc.returncode)
    return json.loads(proc.stdout) if proc.stdout.strip() else {}


def main():
    check = subprocess.run(["gh", "auth", "status"], text=True, capture_output=True)
    if check.returncode != 0:
        print("GitHub CLI is not authenticated yet. Run: gh auth login -w", file=sys.stderr)
        sys.exit(1)

    print("1/4 Updating GitHub profile metadata...")
    gh_api("/user", method="PATCH", body=PROFILE_PAYLOAD)

    print(f"2/4 Updating {OWNER}/{MAIN_REPO} description & homepage...")
    gh_api(f"/repos/{OWNER}/{MAIN_REPO}", method="PATCH", body=REPO_PAYLOAD)

    print(f"3/4 Setting topics on {OWNER}/{MAIN_REPO}...")
    gh_api(f"/repos/{OWNER}/{MAIN_REPO}/topics", method="PUT", body=REPO_TOPICS)

    print(f"4/4 Updating profile README repository {OWNER}/{OWNER}...")
    existing = gh_api(f"/repos/{OWNER}/{OWNER}", method="GET", allow_fail=True)
    if existing is None:
        gh_api(
            "/user/repos",
            method="POST",
            body={
                "name": OWNER,
                "description": "Profile README",
                "private": False,
                "auto_init": True,
            },
        )
    readme_meta = gh_api(f"/repos/{OWNER}/{OWNER}/contents/README.md", method="GET", allow_fail=True)
    put_body = {
        "message": "docs: refine profile README to minimal editorial style",
        "content": base64.b64encode(PROFILE_README.encode("utf-8")).decode("ascii"),
    }
    if isinstance(readme_meta, dict) and readme_meta.get("sha"):
        put_body["sha"] = readme_meta["sha"]
    gh_api(f"/repos/{OWNER}/{OWNER}/contents/README.md", method="PUT", body=put_body)

    print(f"DONE: https://github.com/{OWNER}")


if __name__ == "__main__":
    main()
