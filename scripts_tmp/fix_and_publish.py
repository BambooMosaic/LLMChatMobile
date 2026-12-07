import io, os, sys, shutil, subprocess, time

BASE = r'C:\workspace\workspace1'
DESK = os.path.join(BASE, 'LLMChatDesktop')
LIBS = os.path.join(DESK, 'build', 'libs')
JAR_ALL = os.path.join(LIBS, 'LLMChat_Desktop_beta0.1.0-all.jar')
PKG = os.path.join(BASE, '桌面端安装包')
JAR_DST = os.path.join(PKG, 'LLMChat_Desktop_beta0.1.0_jar.jar')
EXE_ZIP = os.path.join(PKG, 'LLMChat_Desktop_beta0.1.0_exe.zip')
TAG = 'desktop-beta0.1.0'
NL = '\n'

def run(cmd, **kw):
    return subprocess.run(cmd, capture_output=True, text=True,
                          encoding='utf-8', errors='replace', **kw)

# 1. 修复 build.gradle.kts 的 jarAll from()（幂等：已修复则跳过）
gb = os.path.join(DESK, 'build.gradle.kts')
src = io.open(gb, encoding='utf-8').read()
old = ('    from(sourceSets.main.get().output)' + NL +
       '    from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) }) {')
new = ('    from(sourceSets.main.get().output)' + NL +
       '    // 复合构建下不能在配置期急切解析 runtimeClasspath（beforeEvaluate 报错），' + NL +
       '    // 用惰性 Provider 形式把解析推迟到任务执行期' + NL +
       '    from({' + NL +
       '        configurations.runtimeClasspath.get().filter { it.name.endsWith("jar") }' + NL +
       '            .map { if (it.isDirectory) it else zipTree(it) }' + NL +
       '    }) {')
if old in src:
    src = src.replace(old, new)
    io.open(gb, 'w', encoding='utf-8', newline='').write(src)
    print('build.gradle.kts from() fixed')
elif new in src:
    print('build.gradle.kts already fixed')
else:
    print('WARN: neither pattern found in build.gradle.kts')
    sys.exit(1)

# 2. 重建 fat jar（Windows 下用 shell=True 跑 gradlew.bat + cwd）
if not os.path.exists(JAR_ALL):
    r = run('gradlew.bat jarAll --console=plain', cwd=DESK, shell=True)
    print('rebuild rc:', r.returncode)
    if not os.path.exists(JAR_ALL):
        print('FATAL: jar still missing after rebuild')
        sys.exit(1)
print('jar size:', os.path.getsize(JAR_ALL))

# 3. 复制 jar 到安装包目录
shutil.copyfile(JAR_ALL, JAR_DST)
print('jar copied:', os.path.getsize(JAR_DST))

# 4. push main + tag（重试）
ok = False
for i in range(4):
    r = run(['git', '-C', BASE, 'push', 'origin', 'main', TAG])
    if r.returncode == 0:
        print('push ok'); ok = True; break
    print('push retry', i + 1, ':', (r.stderr or r.stdout).strip()[-160:])
    time.sleep(10 * (i + 1))
if not ok:
    print('WARN: push still failing (网络), release 先行, 稍后手动补推')

# 5. 发布 release（双资产，重试）
rel_ok = False
for i in range(3):
    r = run(['gh', 'release', 'create', TAG,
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

# 6. 核验
if rel_ok:
    r = run(['gh', 'release', 'view', TAG, '--json', 'assets,isPrerelease'])
    print('view:', r.stdout[:500])
print('DONE. push ok =', ok, '; release ok =', rel_ok)
