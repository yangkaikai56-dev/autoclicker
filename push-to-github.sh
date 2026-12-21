#!/bin/sh
# 用法:在本地或这里生成仓库并推送到 GitHub。
# 需要先安装 gh 并登录: gh auth login
set -e
REPO="${1:-autoclicker}"
echo "创建并推送仓库: $REPO"
gh repo create "$REPO" --public --source=. --remote=origin --push
echo "完成。去 GitHub 仓库的 Actions 页面下载 APK。"
