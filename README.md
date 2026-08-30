# Godot TapTap Android 插件

基于 TapTap SDK v4 与 Dirichlet 广告 SDK 的 Godot 4.x Android 集成插件。

## 更新日志

### v1.1.1

- **账号上报改用官方 v4 `TapTapEvent.setUserId` / `clearUser`**：上报真实账号并注册账号（users 表）、触发 `user_login`。
- **账号上报会话内去重**：重复 `set_user()` 相同账号不再重复上报，避免账号表重复建档。
- **游客账号改由游戏层主动上报**：新增公开 `get_guest_account_id()`，未登录时插件不再自动上报游客 ID。
- **修复 track_event 无法上报**：根因是 `_plugin.has_method("trackEvent")` 查询的是 ClassDB 方法表，对 Java 插件反射方法恒返回 false，导致事件被误判为"旧 AAR"静默丢弃；现改为直接调用，与 `unlockAchievement`/`setUser` 一致。

### v1.1.0

- **设置账号（TapDB）**：SDK 初始化后自动上报账号（登录用户 openId / 游客稳定 ID），支撑后台活跃数据统计；新增 `set_user()` / `clear_user()` API。
- **异步初始化**：主线程延迟初始化 + Activity 就绪自动重试 + 看门狗线程转储，修复"SDK 永远初始化中"问题。
- **成就模块**：新增 `init_achievements()` / `unlock_achievement()` / `show_achievements()`。
- **自定义事件**：新增 `track_event()` / `trackEvent`（TapTapEvent.logEvent），可上报 `level_pass` 等通关埋点，用于后台"通过关卡数-玩家数"分析；需先在 TapDB 后台"配置-事件管理"登记事件与属性。
- **运行时权限**：新增 `request_runtime_permissions()` 及 `permissions_result` 信号。
- **调试增强**：崩溃日志、logcat 捕获与完整线程堆栈转储。
- **依赖变更**：新增 `tap-achievement`、`tap-db`、`tap-initializer-api`，已同步 gdap / build.gradle 并重建 AAR。

## 功能特性

- **TapTap 登录** — 一键 TapTap 账号登录
- **防沉迷（健康系统/合规）** — 实名认证与游戏时长限制
- **云存档** — 游戏数据上传/下载 TapTap 云存档
- **排行榜** — 提交与查询排行榜分数
- **好友** — 获取 TapTap 好友列表
- **成就** — 解锁成就、展示成就页面
- **数据统计（TapDB）** — 上报 `user_login` 事件与"设置账号"，支撑开发者后台**活跃数据**统计
- **运行时权限** — 请求通知、媒体、存储等动态权限
- **激励视频广告** — Dirichlet Ad SDK 4.2.5.0 集成
- **异步初始化** — SDK 初始化不阻塞主线程，自动重试等待 Activity 就绪，避免"永远初始化中"
- **调试日志** — 崩溃日志、logcat 捕获与完整堆栈转储
- **Mock 模式** — 非安卓平台（编辑器/桌面）自动降级为模拟响应，便于调试游戏逻辑

## 环境要求

- Godot 4.6+
- Android minSdk 24+
- TapTap 开发者账号 （Client ID、Client Token）
- Dirichlet 广告开发者账号 （Media ID、Media Key、Space ID）

## 快速开始

### 1. 安装插件

将 `addons/taptap_android/` 目录复制到你的 Godot 项目的 `addons/` 目录下。

### 2. 启用插件

Godot 编辑器：**项目 → 项目设置 → 插件 → 启用 "TapTap Android"**

### 3. 添加 Autoload 单例

**项目 → 项目设置 → Autoload**，添加：

| 名称 | 路径 |
|------|------|
| TapTapManager | `res://addons/taptap_android/scripts/tap_tap_manager.gd` |
| AdManager | `res://addons/taptap_android/scripts/ad_manager.gd` |

### 4. 配置 AdApplication（广告必需）

1. 将 `addons/taptap_android/android_build_template/AdApplication.java` 复制到你的 Android 构建模板：
   `android/build/src/main/java/com/godot/game/AdApplication.java`

2. 在任意脚本中（广告调用之前）尽早配置广告参数：
   ```gdscript
   AdApplication.configure(media_id, media_key, "你的应用名", tap_client_id)
   ```

3. 修改 `android/build/src/main/AndroidManifest.xml`：
   ```xml
   <application android:name=".AdApplication" ...>
   ```

> 注意：也可参照 `examples/integration_example.gd` 中的示例。

### 5. 初始化 SDK

```gdscript
func _ready():
    # 等待 TapTapManager 就绪
    TapTapManager.sdk_initialized.connect(_on_sdk_initialized)
    TapTapManager.login_success.connect(_on_login_success)
    TapTapManager.anti_addiction_callback.connect(_on_anti_addiction)

    # 初始化 TapTap SDK（Android 上为异步流程）
    TapTapManager.init_sdk("your_client_id", "your_client_token", "")

func _on_sdk_initialized():
    print("TapTap SDK 初始化完成")

    # 初始化防沉迷
    TapTapManager.init_anti_addiction("your_client_id")

    # 初始化云存档
    TapTapManager.init_cloud_save()

    # 初始化排行榜
    TapTapManager.init_leaderboard()

    # 初始化好友
    TapTapManager.init_friends()

    # 初始化成就
    TapTapManager.init_achievements()

    # 配置并初始化广告 SDK
    AdManager.configure("your_media_id", "your_media_key", "your_tap_client_id")
    AdManager.init_ad()

func _on_login_success(user_info: Dictionary):
    print("登录成功: ", user_info)
    # 登录后检查防沉迷
    TapTapManager.check_anti_addiction()

func _on_anti_addiction(code: String, message: String):
    match code:
        "500":
            print("登录成功 / 无限制")
        "1030":
            print("游戏时间已到，应退出游戏")
        _:
            print("防沉迷回调 code=%s msg=%s" % [code, message])
```

### 6. 活跃数据 / 设置账号（TapDB）

要在 TapTap 开发者后台看到**活跃数据**（日活/月活等），需要上报玩家账号。插件内置了以下能力：

- **账号上报使用官方 v4 接口**：`TapTapEvent.setUserId()`（登录时上报真实账号并注册账号、触发 `user_login` 事件）、`TapTapEvent.clearUser()`（登出清除）。
- **已登录玩家**：登录成功/缓存登录后自动上报 TapTap 真实账号（openId），无需手动处理。
- **会话内去重**：同一会话内重复 `set_user()` 相同账号不会重复上报，避免账号表重复建档。
- **游客玩家**：插件提供 `get_guest_account_id()`（持久化于 `user://taptap_guest_id`，跨会话稳定）。请在游戏"以游客身份进入游戏"流程中主动调用（未登录时不自动上报游客账号，避免登录后出现 guest 与真实账号两份档案）：

```gdscript
# 以游客身份进入游戏时
TapTapManager.set_user(TapTapManager.get_guest_account_id())
```

手动上报/清除：

```gdscript
TapTapManager.set_user("your_user_id")    # 上报账号（游戏自定义 ID 或 TapTap openId）
TapTapManager.clear_user()                 # 登出时清空账号
```

### 7. 激励视频广告

```gdscript
func show_rewarded_ad():
    if AdManager.is_loading():
        print("广告正在加载，请稍候")
        return
    AdManager.rewarded_complete.connect(_on_ad_reward)
    AdManager.rewarded_close.connect(_on_ad_close)
    AdManager.rewarded_load_failed.connect(_on_ad_failed)
    AdManager.load_rewarded_video("your_space_id")

func _on_ad_reward(reward_info: String):
    print("广告奖励: ", reward_info)
    # 发放奖励给玩家

func _on_ad_close():
    print("广告已关闭")

func _on_ad_failed(reason: String):
    print("广告加载失败: ", reason)
```

### 8. 云存档

```gdscript
func save_game():
    var save_data = JSON.stringify({"level": 5, "coins": 100})
    TapTapManager.save_to_cloud(save_data, "第 5 关 - 100 金币")

func load_game():
    TapTapManager.cloud_save_list.connect(_on_save_list)
    TapTapManager.load_cloud_save_list()

func _on_save_list(archives_json: String):
    var json = JSON.new()
    if json.parse(archives_json) == OK:
        var archives = json.data.get("archives", [])
        if archives.size() > 0:
            TapTapManager.load_cloud_save_data(
                archives[0]["archiveId"],
                archives[0]["fileId"]
            )
```

### 9. 成就

```gdscript
# SDK 初始化完成后调用一次（登录成功后可再次调用以刷新数据）
TapTapManager.init_achievements()

# 解锁成就（传入 TapTap 后台配置的显示 ID）
TapTapManager.unlock_achievement("achievement_display_id")

# 展示成就页面
TapTapManager.show_achievements()
```

### 10. 运行时权限

在应用启动早期调用，用于申请通知、媒体等动态权限（结果通过 `permissions_result` 信号返回）：

```gdscript
TapTapManager.request_runtime_permissions()
TapTapManager.permissions_result.connect(func(result: String):
    print("权限申请结果: ", result)
)
```

## API 参考

### TapTapManager（Autoload）

| 方法 | 说明 |
|--------|-------------|
| `init_sdk(client_id, client_token, server_url)` | 初始化 TapTap SDK（异步） |
| `is_sdk_initialized() -> bool` | SDK 是否已初始化完成 |
| `login()` | 开始 TapTap 登录流程 |
| `logout()` | 退出 TapTap 登录 |
| `is_logged_in() -> bool` | 是否已登录 |
| `is_sdk_logged_in() -> bool` | SDK 是否存在登录会话 |
| `get_user_info() -> Dictionary` | 获取当前用户信息 |
| `get_display_user_id() -> String` | 获取展示用用户 ID |
| `init_anti_addiction(client_id)` | 初始化防沉迷模块 |
| `check_anti_addiction()` | 开始合规检查 |
| `exit_anti_addiction()` | 退出防沉迷 |
| `init_cloud_save()` | 初始化云存档模块 |
| `save_to_cloud(data, summary)` | 上传数据到云端 |
| `load_cloud_save_list()` | 加载云存档列表 |
| `load_cloud_save_data(archive_id, file_id)` | 加载云存档数据 |
| `delete_cloud_save(archive_id)` | 删除云存档 |
| `init_leaderboard()` | 初始化排行榜模块 |
| `submit_leaderboard_score(id, score)` | 提交分数 |
| `load_leaderboard_scores(id, collection, page)` | 加载排行榜 |
| `init_friends()` | 初始化好友模块 |
| `get_friends_list(next_page_token)` | 获取好友列表 |
| `init_achievements()` | 初始化成就数据 |
| `unlock_achievement(id)` | 解锁成就 |
| `show_achievements()` | 展示成就页面 |
| `set_user(user_id)` | 上报 TapDB 账号（活跃数据），会话内去重 |
| `get_guest_account_id()` | 获取持久化游客账号 ID（游客身份进入游戏时配合 `set_user()` 使用） |
| `clear_user()` | 清空 TapDB 账号 |
| `track_event(event_name, properties)` | 上报自定义事件（如 `level_pass`，需后台登记事件与属性） |
| `request_runtime_permissions()` | 申请运行时权限 |
| `is_mock_mode() -> bool` | 是否运行在 mock 模式 |

### AdManager（Autoload）

| 方法 | 说明 |
|--------|-------------|
| `configure(media_id, media_key, tap_client_id)` | 配置广告参数 |
| `init_ad()` | 初始化广告 SDK |
| `request_permissions()` | 申请设备权限 |
| `is_initialized() -> bool` | 广告 SDK 是否已初始化 |
| `is_loading() -> bool` | 广告是否加载中 |
| `load_rewarded_video(space_id)` | 加载并自动展示激励视频 |
| `show_rewarded_video(reward_type)` | 展示已加载的激励视频 |

## 重要注意事项

### 异步初始化

TapTapSdk.init() 必须在**主线程**且 Activity 处于 resumed 状态时调用。插件内部会：
- 延迟到主线程执行初始化；
- Activity 未就绪时每 300ms 自动重试；
- 8 秒看门狗线程在初始化卡死时输出全线程堆栈便于定位。

因此请使用 `sdk_initialized` 信号确认初始化完成后再调用业务模块初始化，不要在 `init_sdk()` 调用后立即调用 `init_anti_addiction()` 等。

### 广告 SDK 初始化

Dirichlet 广告 SDK **必须**在 `Application.onCreate()` 中初始化（使用 `AdApplication.java` 模板），否则会报错误码 100001（广告素材未找到）。

### 隐私合规

`TapAdCustomController` 中各隐私回调默认返回 `true`，这是广告 SDK 获取设备信息进行定向投放所必需的。请根据自身隐私政策调整。

### Mock 模式

在非安卓平台（编辑器、PC 等）上，`TapTapManager` 与 `AdManager` 会自动进入 mock 模式，模拟成功响应（带延时），方便在无真机情况下调试游戏逻辑。

### Godot `has_method()` / `has_signal()` 陷阱

`@UsedByGodot` 注解的方法与 `getPluginSignals()` 注册的信号，`has_method()`/`has_signal()` 可能返回 `false`。请直接调用/连接，而不是先做存在性判断。

### 信号参数类型

Godot `emitSignal` 不支持 Java 基本类型（`int`、`boolean`、`float`）。所有信号参数必须使用 `String` 类型。

### `@UsedByGodot` 默认参数

Kotlin 默认参数不被 Godot 的 JNI 桥接支持，所有参数都应视为必填。

## 从源码构建 AAR

如需修改 Kotlin 插件代码：

1. 安装支持 Kotlin 2.1.0 的 Android Studio
2. 将 `godot-lib.4.6.3.stable.template_release.aar` 复制到 `android_plugin_source/app/libs/`（该文件来自 Godot 导出模板，不应提交到仓库）
3. 执行构建：
   ```bash
   cd android_plugin_source
   ./gradlew assembleRelease
   ```
4. 将 `app/build/outputs/aar/app-release.aar` 复制为 `addons/taptap_android/android/taptap_plugin.aar`

## 目录结构

```
godot-taptap-android/
├── addons/taptap_android/              # Godot 插件（复制到你的项目）
│   ├── plugin.cfg                      # 编辑器插件配置
│   ├── plugin.gd                       # 编辑器插件脚本
│   ├── android/                        # Android 插件文件
│   │   ├── TapTapPlugin.gdap           # TapTap 插件描述文件
│   │   ├── AdPlugin.gdap               # 广告插件描述文件
│   │   ├── taptap_plugin.aar           # 编译好的插件 AAR
│   │   └── dirichlet_ad_4.2.5.0.aar    # Dirichlet 广告 SDK
│   ├── scripts/                        # GDScript 单例
│   │   ├── tap_tap_manager.gd          # TapTap SDK 封装
│   │   └── ad_manager.gd               # 广告 SDK 封装
│   └── android_build_template/         # 复制到 android/build/ 的文件
│       ├── AdApplication.java          # 广告 SDK Application 模板
│       └── AndroidManifest.xml.patch   # Manifest 修改指引
├── android_plugin_source/              # AAR 对应的 Kotlin 源码
│   ├── app/
│   │   ├── build.gradle
│   │   └── src/main/java/com/godot/taptap/
│   │       ├── taptap/TapTapPlugin.kt
│   │       └── ad/AdPlugin.kt
│   ├── build.gradle
│   ├── settings.gradle
│   └── gradle.properties
└── examples/                           # 示例代码
```

## SDK 版本

| SDK | 版本 |
|-----|---------|
| TapTap SDK | 4.10.2 |
| Dirichlet 广告 SDK | 4.2.5.0 |
| Kotlin | 2.1.0 |
| Godot | 4.6+ |

## License

MIT