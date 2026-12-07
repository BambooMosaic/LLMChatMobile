import os, shutil, subprocess, time

BASE = r'C:\workspace\workspace1'
JAR_SRC = os.path.join(BASE, 'LLMChatDesktop', 'build', 'libs', 'LLMChat_Desktop_beta0.1.0-all.jar')
JAR_DST = os.path.join(BASE, '桌面端安装包', 'LLMChat_Desktop_beta0.1.0_jar.jar')
EXE_ZIP = os.path.join(BASE, '桌面端安装包', 'LLMChat_Desktop_beta0.1.0_exe.zip')
TAG = 'desktop-beta0.1.0'

def run(args, **kw):
    return subprocess.run(args, capture_output=True, text=True, encoding='utf-8', errors='replace', **kw)

# 1. jar 存在性
print('jar exists:', os.path.exists(JAR_SRC), os.path.getsize(JAR_SRC) if os.path.exists(JAR_SRC) else -1)

# 2. push main + tag（重试 3 次）
for i in range(3):
    r = run(['git', '-C', BASE, 'push', 'origin', 'main', TAG])
    if r.returncode == 0:
        print('push ok'); print(r.stdout[-300:]); break
    print('push retry', i + 1, r.stderr[-200:]); time.sleep(5)
else:
    print('PUSH FAILED'); sys.exit(1)

# 3. 复制 jar
if not os.path.exists(JAR_DST) or os.path.getsize(JAR_DST) != os.path.getsize(JAR_SRC):
    shutil.copyfile(JAR_SRC, JAR_DST)
print('jar copied:', os.path.exists(JAR_DST), os.path.getsize(JAR_DST))

# 4. 发布 release（exe zip + jar 双资产）
print('exe zip exists:', os.path.exists(EXE_ZIP))
r = run(['gh', 'release', 'create', TAG,
         EXE_ZIP, JAR_DST,
         '--prerelease',
         '--title', 'Desktop beta0.1.0',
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
print('release rc:', r.returncode)
print((r.stdout + r.stderr)[-400:])

# 5. 核验
r = run(['gh', 'release', 'view', TAG, '--json', 'assets,isPrerelease'])
print('view:', r.stdout[:500])
r = run(['gh', 'release', 'list', '--limit', '2'])
print(r.stdout)
