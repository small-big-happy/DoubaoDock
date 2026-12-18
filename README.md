# DoubaoDock · 豆包侧栏

将 Windows 豆包桌面客户端嵌入 PyCharm 右侧工具窗口。使用已有账号与会话，不读取聊天记录，不自动发送代码，无需 API Key。个人开发的非官方插件。

## 快速开始

适用环境为 Windows x64、PyCharm Professional 2024.1.4（PY-241.18034.82）和已安装的豆包桌面端。

1. 从 [Releases](https://github.com/small-big-happy/DoubaoDock/releases) 下载 `DoubaoDock-1.1.0.zip`，无需解压。
2. 在 Settings → Plugins → 齿轮 → Install Plugin from Disk 选择 ZIP，然后正常重启 PyCharm。
3. 打开项目，在编辑器按 **Alt+D**，或选择 View → Tool Windows → 豆包。插件会尝试查找或启动桌面客户端。使用自定义安装位置时先手动打开豆包。
4. 拖动侧栏边缘调整宽度。标题栏提供“重新连接豆包”和“独立窗口”。手动切到桌面后，点击“连接豆包”回到侧栏。

## 1.1.0

- 连接后隐藏额外状态行，保留客户端自身的操作区。标题栏使用 IDE 自带按钮，侧栏图标改为蓝色线框气泡。
- 响应窗口尺寸变化，减少空闲时的定时检查。窗口丢失后短暂等待客户端重新出现，超时后提供手动重连。主动退出客户端时不会持续拉起进程。
- 通过 Tools → 打开或收起豆包 切换侧栏。在 Settings → Keymap 搜索该操作可以改键。焦点在豆包输入框中时，先点击编辑器再按快捷键。

## 可选配色

从同一版本下载 DoubaoNight-1.0.0.zip，按插件安装方式安装并重启。在 Appearance & Behavior → Appearance 选择 Doubao Night，在 Editor → Color Scheme 中导入 DoubaoBlack.icls，选择 Doubao Black。要恢复原色，两处都选 Dark。

## 故障处理

- 同一个桌面窗口只能被一个项目接管。切换项目时，先收起原侧栏。若连接失败，关闭豆包弹窗，确认两个程序使用相同的权限和兼容的 DPI 模式。
- 客户端更新可能改变窗口类或最小尺寸。内容裁切时先加宽侧栏。黑屏、失焦时尝试重新连接，或切换为独立窗口。
- 正常关闭项目时会尝试还原原窗口。IDE 被强制结束或客户端无响应时不能保证恢复，可从托盘唤出或重启豆包。语音、文件拖放和全局快捷键取决于客户端与系统环境。
- 通过 Settings → Plugins → Installed 搜索“豆包侧栏”停用或卸载。

## 构建和测试

使用 PowerShell 7。设置 PYCHARM_HOME 指向上述 PyCharm 安装根目录，确保其 JBR 带有 javac 且 PATH 可运行 JDK 的 jar 命令。

```powershell
./build.ps1
./test.ps1 -Normal
```

产物在 dist。默认测试使用独立进程创建的模拟窗口，覆盖嵌入、尺寸同步、收起、独立窗口、重连、进程意外退出及恢复。要测试真实窗口，请先在 IDE 中解除嵌入并打开桌面客户端，再执行 ./test.ps1 -Live。真实窗口会短暂移动，测试不会发送聊天消息。
