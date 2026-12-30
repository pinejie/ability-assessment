#!/usr/bin/env bash
# 能力测评系统 —— 生产发布脚本
#
# 用法：
#   ./deploy.sh            只发布（要求产物已构建，做法见 --build）
#   ./deploy.sh --build    先构建前端 dist + 后端 jar，再发布
#   ./deploy.sh --build-only  只构建，不动服务
#
# 说明：本机用 user service 托管（Linger=yes），不是 system unit。
#      操作前必须设 XDG_RUNTIME_DIR，脚本内已处理。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MVN=/home/wgd/apache-maven-3.9.16/bin/mvn
NODE_BIN=/home/wgd/.nvm/versions/node/v20.20.2/bin
export XDG_RUNTIME_DIR=/run/user/1000
export PATH="$NODE_BIN:/usr/local/bin:/usr/bin:/bin"

DO_BUILD=0
BUILD_ONLY=0
for arg in "$@"; do
  case "$arg" in
    --build) DO_BUILD=1 ;;
    --build-only) DO_BUILD=1; BUILD_ONLY=1 ;;
    *) echo "未知参数: $arg"; exit 1 ;;
  esac
done

log() { printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }

# ==================== 部署前置防线：只允许主工作区的主分支发布 ====================
#
# 背景（2026-12-30 事故）：并行会话从 .claude/worktrees/ 下的 IDP worktree 构建
# 部署，其分支不含主分支上的 SSO 防串号修复，产物覆盖线上 dist —— 修复被静默
# 回滚，用户复测「切号仍显老账号」。worktree 是独立代码副本，构建产物自然缺
# 主分支的新提交；而 systemd 服务读的是主工作区的固定路径，谁构建谁覆盖。
#
# 规矩（与 .claude/rules/dev-commands.rules 同步维护）：
#   1. 部署只走主工作区（本脚本所在的 /home/wgd/ws/ability-assessment）
#   2. 部署前先把当前 worktree 的内容合并到主分支，保证主分支包含全部已提交工作
#   3. 主分支 = MAIN_BRANCH（当前 feat/rater-comment-menu-groups，开发主线）
#
# 边界说明：本防线只对「带本段的脚本」生效。旧分支/worktree 里的旧版 deploy.sh
# 没有这段，从那里调旧脚本拦不住 —— 根治靠把各分支合并进主分支后删旧 worktree
# （合并是另一条任务线）。本段拦住的是主工作区里的日常误操作。
MAIN_BRANCH="feat/rater-comment-menu-groups"

deploy_guard() {
  # ① 不在 worktree 里部署：worktree 有自己的分支，产物必缺主分支提交。
  #    判定用 --git-dir（worktree 是 .git/worktrees/<name>，主工作区是 .git 本身）；
  #    不能用 --git-common-dir —— 它在 worktree 里也返回主 .git，区分不了。
  #    另外脚本若被 worktree 自己的副本调用，ROOT 在 worktree 下、但 cwd 在主区时
  #    也属误用 —— 两种都以「当前目录归属」一票判定。
  local gitdir cwd_real
  gitdir=$(git rev-parse --path-format=absolute --git-dir 2>/dev/null || true)
  if [[ "$gitdir" == "$ROOT/.git/worktrees/"* ]]; then
    echo "❌ 检测到在 worktree 里执行部署 —— 已拒绝"
    echo "   当前 git 目录: $gitdir"
    echo "   部署只走主工作区：cd $ROOT && ./deploy.sh"
    echo "   若你改了东西，先在 worktree 提交并合并进主分支 $MAIN_BRANCH"
    exit 1
  fi
  # 脚本副本在 worktree 里被调用（不管 cwd 在哪）同样拒绝：ROOT 本身落在 worktree 下
  if [[ "$ROOT" == *".claude/worktrees/"* ]]; then
    echo "❌ 这是 worktree 里的 deploy.sh 副本 —— 已拒绝部署"
    echo "   worktree 的脚本可能是旧版（无最新防线）。部署只走主工作区的 deploy.sh"
    exit 1
  fi
  # 未提交改动不拦（历史上有过部署时带测试性改动的情况），但亮出来让人知情
  if ! git diff --quiet || ! git diff --cached --quiet; then
    log "⚠️  工作区有未提交改动（将一并构建进产物，注意是否为预期内容）"
    git status --porcelain | head -5
  fi
  # ② 只允许主分支：其他分支先合并进主分支再部署
  local branch
  branch=$(git branch --show-current)
  if [[ "$branch" != "$MAIN_BRANCH" ]]; then
    echo "❌ 当前分支是 $branch，不是主分支 $MAIN_BRANCH —— 已拒绝部署"
    echo "   先切换/合并：git checkout $MAIN_BRANCH && git merge <你的分支>"
    exit 1
  fi
  # ③ 主分支不得落后远端：落后说明别处有新提交没同步进来，发出去的就是旧代码
  git fetch --quiet origin "$MAIN_BRANCH" 2>/dev/null || true
  if [[ "$(git rev-list --count "$MAIN_BRANCH..origin/$MAIN_BRANCH" 2>/dev/null || echo 0)" != "0" ]]; then
    echo "❌ 本地 $MAIN_BRANCH 落后 origin/$MAIN_BRANCH —— 已拒绝部署"
    echo "   先同步：git pull --ff-only origin $MAIN_BRANCH"
    git log --oneline "$MAIN_BRANCH..origin/$MAIN_BRANCH" | head -5
    exit 1
  fi
  log "部署前置检查通过：主工作区 · 主分支 $MAIN_BRANCH · 与远端同步"
}

deploy_guard

if [[ $DO_BUILD -eq 1 ]]; then
  # 前置检查：.env.production 被 .gitignore 排除、新机器上不存在。
  # 缺它时 Vite 会把 import.meta.env.VITE_API_BASE_URL 替成字面量 undefined，
  # 构建照常成功、dist 也照常产出，但线上 SSO 跳转会变成 undefined/auth/sso/login。
  # 这种坏包不报错，只会在用户点登录时暴露，所以在构建前就拦住。
  if [[ ! -f "$ROOT/frontend/.env.production" ]]; then
    cat <<'EOF'
❌ 缺少 frontend/.env.production —— 已中止构建

   这个文件被 .gitignore 排除，需要每台机器自行创建一次：
     printf 'VITE_API_BASE_URL=/api/v1\n' > frontend/.env.production

   不建也能构建成功，但产物里 SSO 跳转会指向 undefined/auth/sso/login。
EOF
    exit 1
  fi
  # 只校验变量存在与否；值本身允许按环境覆盖（例如独立域名部署）。
  if ! grep -q '^[[:space:]]*VITE_API_BASE_URL[[:space:]]*=' "$ROOT/frontend/.env.production"; then
    echo "❌ frontend/.env.production 存在但未定义 VITE_API_BASE_URL，已中止构建"
    exit 1
  fi

  log "构建前端 dist"
  (cd "$ROOT/frontend" && pnpm build)

  # 构建后校验产物：把 undefined 跳转挡在发布之前。
  if grep -rqs 'undefined/auth/sso/login' "$ROOT/frontend/dist"; then
    echo "❌ dist 中检测到 undefined/auth/sso/login，说明 VITE_API_BASE_URL 未生效，已中止发布"
    exit 1
  fi

  log "构建后端 jar（跳过测试，测试请单独跑 ./deploy.sh --test）"
  (cd "$ROOT/backend" && "$MVN" -q package -DskipTests)

  # 把产物复制成「服务实际运行的那一份」，并原子替换。
  #
  # 为什么服务跑的是 backend/app.jar 而不是 target/ 里那个：mvn package 是**原地截断重写**
  # 同一个 inode，而 systemd 里正在跑的 JVM 还开着 target/ability-assessment-1.0.0.jar。
  # 业务跑到某个尚未加载的内嵌类时（实测：导入链路里的 PaImportStructure$BandModel），
  # JVM 回 jar 里读到的已是被改写过的字节，直接抛 NoClassDefFoundError —— 表现为
  # 「明明没改那块代码，功能突然报类型不存在」，且只在那几十秒窗口里偶发。
  # 服务改跑 app.jar 后，mvn 怎么写 target/ 都碰不到运行中的文件；
  # 部署靠 cp + mv 原子替换，旧 JVM 继续持有旧 inode，重启后新进程打开新文件。
  cp -f "$ROOT/backend/target/ability-assessment-1.0.0.jar" "$ROOT/backend/app.jar.new"
  mv -f "$ROOT/backend/app.jar.new" "$ROOT/backend/app.jar"
fi

if [[ $BUILD_ONLY -eq 1 ]]; then
  log "仅构建完成，未重启服务"
  exit 0
fi

# 产物存在性检查：缺失就明确报错，不要含糊
[[ -f "$ROOT/frontend/dist/index.html" ]] || { echo "❌ 缺少 frontend/dist/index.html，先跑 ./deploy.sh --build"; exit 1; }
[[ -f "$ROOT/backend/app.jar" ]] || { echo "❌ 缺少 backend/app.jar，先跑 ./deploy.sh --build"; exit 1; }

log "重启后端 ability-backend"
systemctl --user restart ability-backend

# 等后端真正起来（最多 90 秒），失败就打印日志并退出，别假装成功
for i in $(seq 1 45); do
  # 探活用真实存在的业务路径（/api/v1/ability/category/list 随 P3 退役）：
  # curl 不带 --fail，401 也算「端口已通、应用已起」。
  if curl -s -o /dev/null --max-time 2 http://127.0.0.1:8080/api/v1/pa/posts; then
    echo "   后端已就绪（${i}00ms 内）"
    break
  fi
  if [[ $i -eq 45 ]]; then
    echo "❌ 后端 90 秒内未就绪，最近日志："
    journalctl --user -u ability-backend -n 40 --no-pager
    exit 1
  fi
  sleep 2
done

log "重启前端 ability-frontend"
systemctl --user restart ability-frontend
sleep 3

log "发布后自检"
FAIL=0
check() { # $1=描述 $2=期望码 $3=url
  local code
  code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 8 "$3" || echo 000)
  if [[ "$code" == "$2" ]]; then
    printf '   ✅ %-28s %s\n' "$1" "$code"
  else
    printf '   ❌ %-28s 期望 %s 实际 %s\n' "$1" "$2" "$code"
    FAIL=1
  fi
}
check "首页"            200 "http://127.0.0.1:3000/"
check "SSO 回调页深链"   200 "http://127.0.0.1:3000/sso/callback"
check "接口鉴权生效"     401 "http://127.0.0.1:3000/api/v1/pa/posts"
check "源码不可读"       404 "http://127.0.0.1:3000/src/main.ts"
check "在线文档已关闭"   401 "http://127.0.0.1:8080/v3/api-docs"

if [[ $FAIL -ne 0 ]]; then
  echo -e "\n❌ 自检存在失败项，请检查 journalctl --user -u ability-backend / ability-frontend"
  exit 1
fi
echo -e "\n✅ 发布完成"
echo "   日志: journalctl --user -u ability-backend -f"
echo "         journalctl --user -u ability-frontend -f"
