import os, sys, shutil, subprocess, time

BASE = r'C:\workspace\workspace1'
DESK = os.path.join(BASE, 'LLMChatDesktop')
LIBS = os.path.join(DESK, 'build', 'libs')
JAR_ALL = os.path.join(LIBS, 'LLMChat_Desktop_beta0.1.0-all.jar')
PKG = os.path.join(BASE, '桌面端安装包')
JAR_DST = os.path.join(PKG, 'LLMChat_Desktop_beta0.1.0_jar.jar')
EXE_ZIP = os.path.join(PKG, 'LLMChat_Desktop_beta0.1.0_exe.zip')
TAG = 'desktop-beta0.1.0'
sys.path.insert(0, BASE)

def gh(args, **kw):
    return subprocess.run(['gh'] + args, capture_output=True, text=True,
                          encoding='utf-8', errors='replace', **kw)

# 0. 重建 fat jar（若已消失）
if not os.path.exists(JAR_ALL):
    print('jar missing, rebuilding...')
    r = subprocess.run(['./gradlew.bat', 'jarAll', '--console=plain'],
                       cwd=DESK, capture_output=True, text=True,
                       encoding='utf-8', errors='replace')
    print('rebuild:', r.stdout[-200:] if r.returncode == 0 else r.stderr[-400:])
print('jar exists now:', os.path.exists(JAR_ALL),
      os.path.getsize(JAR_ALL) if os.path.exists(JAR_ALL) else -1)

# 1. 立即复制到安装包目录（防再被隔离）
shutil.copyfile(JAR_ALL, JAR_DST)
print('jar copied to pkg:', os.path.getsize(JAR_DST))
print('exe zip exists:', os.path.exists(EXE_ZIP), os.path.getsize(EXE_ZIP))

# 2. push main + tag（重试，间隔递增）
ok = False
for i in range(4):
    r = subprocess.run(['git', '-C', BASE, 'push', 'origin', 'main', TAG],
                       capture_output=True, text=True, encoding='utf-8', errors='replace')
    if r.returncode == 0:
        print('push ok:', r.stdout.strip()[-200:]); ok = True; break
    print('push retry', i + 1, ':', (r.stderr or r.stdout).strip()[-150:])
    time.sleep(10 * (i + 1))
if not ok:
    print('PUSH STILL FAILED — will retry once more at the end')

# 3. 发布 release（重试 3 次）
rel_ok = False
for i in range(3):
    r = gh(['release', 'create', TAG,
            EXE_ZIP, JAR_DST,
            '--prerelease', '--title', 'Desktop beta0.1.0',
            '--notes', 'LLMChat Desktop 首个 beta 公开版本（对齐移动端 1.0.0 修复线）。\n\n'
                       '## 本版包含（相对 alpha0.0.3）\n\n'
                       '- 流式稳定性：深度思考/联网搜索长静默不再被超时误杀\n'
                       '- 生成中切会话发送键不再卡「停止」；一字未生成停止不再留空白气泡\n'
                       '- 冷启动自动恢复上次会话与输入草稿；手动压缩后不再出现会话空白\n'
                       '- 历史图片不再每轮重传；省钱档不再偷跑搜索代理\n'
                       '- 跟随系统主题生效（Windows 深浅色自动切换配对配色，约 3 秒响应）\n'
                       '- 更新公告与提示三语化；版本号切换 beta 线\n\n'
                       '## 两种安装包\n\n'
                       '- LLMChat_Desktop_beta0.1.0_exe.zip：解压双击 LLMChatDesktop.exe，自带运行时无需 Java\n'
                       '- LLMChat_Desktop_beta0.1.0_jar.jar：电脑已装 Java 17+ 的用户直接 java -jar 运行\n\n'
                       '## 说明\n\n'
                       '- 数据保存在 用户目录/.llmchat/，覆盖升级不丢数据；prerelease，稳定通道未建立\n'
                       '- 仅 Windows 分发；关于页品牌为 LLMChatDesktop，仓库仍为 LLMChatMobile\n\n'
                       '下载对应安装包即可使用'])
    if r.returncode == 0:
        print('release created'); rel_ok = True; break
    print('release retry', i + 1, ':', (r.stderr or r.stdout).strip()[-200:])
    time.sleep(15 * (i + 1))

# 4. 核验
if rel_ok:
    r = gh(['release', 'view', TAG, '--json', 'assets,isPrerelease'])
    print('view:', r.stdout[:400])

# 5. push 仍失败的兜底：再试一次
if not ok:
    r = subprocess.run(['git', '-C', BASE, 'push', 'origin', 'main', TAG],
                       capture_output=True, text=True, encoding='utf-8', errors='replace')
    print('final push rc:', r.returncode, (r.stdout + r.stderr).strip()[-200:])
