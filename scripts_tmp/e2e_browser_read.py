import os, sys, time, subprocess
from PIL import Image

ADB = r'C:\Users\asdfj\android-sdk\platform-tools\adb.exe'
DEV = 'emulator-5554'
SHOT = r'C:\workspace\workspace1\screenshots\e2e_shot.png'

def tap(x, y, delay=1.0):
    subprocess.run([ADB, '-s', DEV, 'shell', 'input', 'tap', str(x), str(y)], capture_output=True)
    time.sleep(delay)

def text(s, delay=1.0):
    subprocess.run([ADB, '-s', DEV, 'shell', 'input', 'text', s], capture_output=True)
    time.sleep(delay)

def shot(name):
    subprocess.run([ADB, '-s', DEV, 'exec-out', 'screencap', '-p'],
                   stdout=open(os.path.join(r'C:\workspace\workspace1\screenshots', name), 'wb'))
    time.sleep(0.5)
    return Image.open(os.path.join(r'C:\workspace\workspace1\screenshots', name))

def find_purple_circle(im, y_min=1500):
    """在右下区域找紫色圆形发送按钮的中心"""
    w, h = im.size
    px = im.load()
    rows = {}
    for y in range(max(y_min, h // 2), h):
        cnt = 0
        for x in range(900, w):
            r, g, b = px[x, y][:3]
            if r > 150 and 130 < g < 200 and b > 230:
                cnt += 1
        if cnt > 30:
            rows[y] = cnt
    ys = sorted(rows.keys())
    if not ys:
        return None
    blocks = []
    start = ys[0]; prev = ys[0]
    for y in ys[1:]:
        if y - prev > 5:
            blocks.append((start, prev)); start = y
        prev = y
    blocks.append((start, prev))
    # 取最底部的连续块（= 发送按钮）
    b = blocks[-1]
    return (985, sum(b) // 2)

def find_input_field(im):
    """找输入框占位文字（给 AI 发送消息）的位置——白色文字在深色背景"""
    w, h = im.size
    px = im.load()
    for y in range(h - 400, h - 200):
        for x in range(60, 400):
            r, g, b = px[x, y][:3]
            if r > 200 and g > 200 and b > 200:
                return (x, y)
    return None

os.chdir(r'C:\workspace\workspace1')

# 步骤 1：点输入框聚焦
tap(450, 2040, 1.5)
im = shot('e2e_s1.png')

# 步骤 2：输入任务文字
text('browser_read%sthis%surl:https://example.com%sand%sreport%sthe%stitle.', 1.5)
im = shot('e2e_s2.png')

# 步骤 3：找发送按钮并 tap
im = shot('e2e_s3.png')
send = find_purple_circle(im)
if send is None:
    # 键盘可能收起后按钮位置不同，再截一次找
    send = find_purple_circle(im)
if send:
    print(f'send at {send}')
    tap(*send, 0.5)
else:
    print('FATAL: send button not found')
    sys.exit(1)

print('sent, waiting 60s for completion...')
time.sleep(60)
subprocess.run([ADB, '-s', DEV, 'shell', 'input', 'keyevent', '111'], capture_output=True)
time.sleep(1)
shot('e2e_final.png')
print('done')
