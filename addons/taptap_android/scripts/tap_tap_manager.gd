extends Node

signal login_success(user_info: Dictionary)
signal login_failed(error: String)
signal login_canceled
signal logout_finished
signal sdk_initialized
signal anti_addiction_callback(code: String, message: String)
signal update_check_result(has_update: bool, info: String)
signal update_available(info: Dictionary)
signal plugin_log(message: String)
signal cloud_save_result(action: String, data: String)
signal cloud_save_list(archives_json: String)
signal cloud_save_data(save_json: String)
signal leaderboard_result(code: String, message: String)
signal leaderboard_scores(scores_json: String)
signal leaderboard_user_score(score_json: String)
signal friends_list(friends_json: String)
signal sdk_api_ready
signal archive_id_updated(archive_id: String)
signal permissions_result(result: String)

var _plugin: Object = null
var _pc_plugin: Object = null
var _is_logged_in: bool = false
var _is_sdk_initialized: bool = false
var _user_info: Dictionary = {}
var _current_archive_id: String = ""
var _current_archive_file_id: String = ""
var _login_time: float = 0.0
var _sdk_api_ready: bool = true
var _api_ready_timer: Timer = null

const PLUGIN_NAME: String = "TapTapPlugin"
const PC_PLUGIN_NAME: String = "TapTapPC"

var _mock_mode: bool = false
var _pc_mode: bool = false
var _pending_login: bool = false
var _should_poll_init: bool = false
var _poll_accum: float = 0.0
var _login_wait_timer: Timer = null
# 本会话已上报给 TapDB 的账号 ID（set_user 去重用），登出时清空
var _reported_tapdb_user: String = ""

func _ready() -> void:
	if OS.get_name() == "Android" and Engine.has_singleton(PLUGIN_NAME):
		_plugin = Engine.get_singleton(PLUGIN_NAME)
		_connect_plugin_signals()
	elif OS.get_name() == "Windows" and Engine.has_singleton(PC_PLUGIN_NAME):
		_pc_plugin = Engine.get_singleton(PC_PLUGIN_NAME)
		_pc_mode = true
		_connect_pc_signals()
		_ensure_pc_plugin_in_tree()
		print("TapTapManager: Running in PC mode (TapTapPC GDExtension)")
	else:
		_mock_mode = true
		print("TapTapManager: Running in mock mode (non-Android/PC platform)")
	# SDK 初始化完成后统一上报 TapDB 账号（覆盖游客与缓存登录会话），
	# 否则后台活跃数据因缺少"设置账号"而统计不到活跃用户。
	sdk_initialized.connect(_report_tapdb_account)

func _ensure_pc_plugin_in_tree() -> void:
	if not _pc_plugin:
		return
	if _pc_plugin.is_inside_tree():
		print("TapTapManager [PC]: TapTapPC node already in scene tree")
		return
	print("TapTapManager [PC]: TapTapPC node not in scene tree, adding it now")
	get_tree().root.call_deferred("add_child", _pc_plugin)

func _process(delta: float) -> void:
	if _pc_plugin and _pc_mode and _is_sdk_initialized:
		_pc_plugin.run_callbacks()
	if _should_poll_init:
		_poll_accum += delta
		if _poll_accum >= 0.2:
			_poll_accum = 0.0
			_poll_init_status()

func _notification(what: int) -> void:
	if what == NOTIFICATION_APPLICATION_FOCUS_IN and _is_logged_in:
		check_login_state()

func _connect_plugin_signals() -> void:
	if not _plugin:
		return
	if _plugin.has_signal("on_sdk_init_result"):
		_plugin.on_sdk_init_result.connect(_on_sdk_init_result)
	if _plugin.has_signal("on_login_success"):
		_plugin.on_login_success.connect(_on_login_success)
	if _plugin.has_signal("on_login_failed"):
		_plugin.on_login_failed.connect(_on_login_failed)
	if _plugin.has_signal("on_login_canceled"):
		_plugin.on_login_canceled.connect(_on_login_canceled)
	if _plugin.has_signal("on_logout_finished"):
		_plugin.on_logout_finished.connect(_on_logout_finished)
	if _plugin.has_signal("on_anti_addiction_callback"):
		_plugin.on_anti_addiction_callback.connect(_on_anti_addiction_callback)
	if _plugin.has_signal("on_update_available"):
		_plugin.on_update_available.connect(_on_update_available)
	if _plugin.has_signal("on_cloud_save_result"):
		_plugin.on_cloud_save_result.connect(_on_cloud_save_result)
	if _plugin.has_signal("on_cloud_save_list"):
		_plugin.on_cloud_save_list.connect(_on_cloud_save_list)
	if _plugin.has_signal("on_cloud_save_data"):
		_plugin.on_cloud_save_data.connect(_on_cloud_save_data)
	if _plugin.has_signal("on_leaderboard_result"):
		_plugin.on_leaderboard_result.connect(_on_leaderboard_result)
	if _plugin.has_signal("on_leaderboard_scores"):
		_plugin.on_leaderboard_scores.connect(_on_leaderboard_scores)
	if _plugin.has_signal("on_leaderboard_user_score"):
		_plugin.on_leaderboard_user_score.connect(_on_leaderboard_user_score)
	if _plugin.has_signal("on_friends_list"):
		_plugin.on_friends_list.connect(_on_friends_list)
	if _plugin.has_signal("on_permissions_result"):
		_plugin.on_permissions_result.connect(_on_permissions_result)
	if _plugin.has_signal("on_log"):
		_plugin.on_log.connect(_on_plugin_log)

func _connect_pc_signals() -> void:
	if not _pc_plugin:
		return
	if _pc_plugin.has_signal("on_login_success"):
		_pc_plugin.on_login_success.connect(_on_pc_login_success)
	if _pc_plugin.has_signal("on_login_failed"):
		_pc_plugin.on_login_failed.connect(_on_login_failed)
	if _pc_plugin.has_signal("on_login_canceled"):
		_pc_plugin.on_login_canceled.connect(_on_login_canceled)
	if _pc_plugin.has_signal("on_sdk_initialized"):
		_pc_plugin.on_sdk_initialized.connect(_on_pc_sdk_initialized)
	if _pc_plugin.has_signal("on_system_state_changed"):
		_pc_plugin.on_system_state_changed.connect(_on_pc_system_state_changed)
	if _pc_plugin.has_signal("on_game_playable_changed"):
		_pc_plugin.on_game_playable_changed.connect(_on_pc_game_playable_changed)
	if _pc_plugin.has_signal("on_dlc_playable_changed"):
		_pc_plugin.on_dlc_playable_changed.connect(_on_pc_dlc_playable_changed)
	if _pc_plugin.has_signal("on_cloud_save_list"):
		_pc_plugin.on_cloud_save_list.connect(_on_pc_cloud_save_list)
	if _pc_plugin.has_signal("on_cloud_save_created"):
		_pc_plugin.on_cloud_save_created.connect(_on_pc_cloud_save_created)
	if _pc_plugin.has_signal("on_cloud_save_updated"):
		_pc_plugin.on_cloud_save_updated.connect(_on_pc_cloud_save_updated)
	if _pc_plugin.has_signal("on_cloud_save_deleted"):
		_pc_plugin.on_cloud_save_deleted.connect(_on_pc_cloud_save_deleted)
	if _pc_plugin.has_signal("on_cloud_save_data"):
		_pc_plugin.on_cloud_save_data.connect(_on_pc_cloud_save_data)
	if _pc_plugin.has_signal("on_achievement_unlocked"):
		_pc_plugin.on_achievement_unlocked.connect(_on_pc_achievement_unlocked)
	if _pc_plugin.has_signal("on_achievement_incremented"):
		_pc_plugin.on_achievement_incremented.connect(_on_pc_achievement_incremented)
	if _pc_plugin.has_signal("on_real_name_result"):
		_pc_plugin.on_real_name_result.connect(_on_pc_real_name_result)
	if _pc_plugin.has_signal("on_compliance_actions"):
		_pc_plugin.on_compliance_actions.connect(_on_pc_compliance_actions)

func is_available() -> bool:
	return _plugin != null or _pc_plugin != null or _mock_mode

func is_mock_mode() -> bool:
	return _mock_mode

func is_pc_mode() -> bool:
	return _pc_mode

func init_sdk(client_id: String, client_token: String, server_url: String) -> void:
	if _pc_mode:
		_init_pc_sdk(client_id, client_token)
		return
	if _mock_mode:
		_is_sdk_initialized = true
		print("TapTapManager [MOCK]: SDK initialized with client_id=%s" % client_id)
		sdk_initialized.emit()
		return
	if not _plugin:
		push_warning("TapTapManager: Plugin not available on this platform")
		return
	# Android：初始化为异步流程，真实结果由原生 on_sdk_init_result 回调确认，
	# 不能在此处无条件置为已初始化（否则原生失败时登录会静默无反应）。
	_plugin.initSDK(client_id, client_token, server_url)
	# 兜底轮询：即使 on_sdk_init_result 信号因时序问题未被接收，
	# 也能通过轮询原生 isInitialized() 感知初始化完成并补发排队登录。
	_should_poll_init = true

func _on_sdk_init_result(success: bool, message: String) -> void:
	_is_sdk_initialized = success
	_stop_login_wait_timeout()
	if success:
		print("TapTapManager: SDK initialized OK")
		sdk_initialized.emit()
		# 若用户在初始化完成前就点了登录，则在此处自动补发一次登录。
		if _pending_login:
			_pending_login = false
			print("TapTapManager: Retrying queued login after SDK init")
			_plugin.login()
	else:
		_should_poll_init = false
		if _pending_login:
			_pending_login = false
			print("TapTapManager: SDK init failed while login pending: %s" % message)
			login_failed.emit("TapTap SDK 初始化失败: %s" % message)
		push_warning("TapTapManager: SDK init failed: %s" % message)

# 兜底：定期查询原生 isInitialized()，感知 SDK 初始化完成。
# 仅当 on_sdk_init_result 信号未被接收时才真正起作用（信号正常时 _is_sdk_initialized 已为 true）。
func _poll_init_status() -> void:
	if _is_sdk_initialized or not _plugin:
		_should_poll_init = false
		return
	if _plugin.has_method("isSdkInitialized") and _plugin.isSdkInitialized():
		print("TapTapManager: SDK init detected via polling (isInitialized=true)")
		_is_sdk_initialized = true
		_stop_login_wait_timeout()
		sdk_initialized.emit()
		if _pending_login:
			_pending_login = false
			print("TapTapManager: Retrying queued login after polling init")
			_plugin.login()
		_should_poll_init = false

func _init_pc_sdk(client_id: String, client_public_key: String) -> void:
	if not _pc_plugin:
		return
	print("TapTapManager [PC]: Initializing SDK with client_id=%s public_key_len=%d" % [client_id, client_public_key.length()])
	if _pc_plugin.check_restart(client_id):
		if OS.is_debug_build():
			print("TapTapManager [PC]: Debug build - skipping restart requirement")
		else:
			print("TapTapManager [PC]: App needs restart via TapTap launcher, quitting")
			get_tree().quit()
			return
	var result = _pc_plugin.init_sdk(client_id, client_public_key)
	print("TapTapManager [PC]: TapSDK_Init result=%d" % result)
	if result == 0:
		_is_sdk_initialized = true
		print("TapTapManager [PC]: SDK initialized successfully")
	else:
		print("TapTapManager [PC]: SDK init result=%d" % result)
		if result == 2:
			print("TapTapManager [PC]: TapTap platform not found, running in standalone mode")
		elif result == 3:
			print("TapTapManager [PC]: Not launched through TapTap, running in standalone mode")
		elif result == 4:
			print("TapTapManager [PC]: Platform version mismatch")
		if OS.is_debug_build():
			_is_sdk_initialized = true
			_pc_mode = false
			_mock_mode = true
			print("TapTapManager [PC]: Debug build - falling back to mock mode for testing")
		else:
			_is_sdk_initialized = false
	sdk_initialized.emit()

func _on_pc_sdk_initialized(result_code: int) -> void:
	print("TapTapManager [PC]: SDK initialized callback, result=%d" % result_code)

func login() -> void:
	if _pc_mode:
		_pc_login()
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			login_failed.emit("TapTap SDK not initialized (mock)")
			return
		print("TapTapManager [MOCK]: Login triggered, simulating success in 1s...")
		get_tree().create_timer(1.0).timeout.connect(_mock_login_success)
		return
	if not _plugin:
		login_failed.emit("TapTap SDK not available on this platform")
		return
	if not _is_sdk_initialized:
		# SDK 初始化是异步的，用户可能过早点击登录。此时不立即判失败，
		# 而是登记待登录，等 on_sdk_init_result 成功回调（或轮询检测到初始化完成）
		# 后自动补发登录，避免误报“TapTap SDK is still initializing”让用户以为登录失败。
		# 仅当初始化最终失败或超时仍未完成时才上报登录失败。
		_pending_login = true
		_should_poll_init = true
		print("TapTapManager: SDK not initialized yet, login queued for after init")
		_start_login_wait_timeout()
		return
	_stop_login_wait_timeout()
	_pending_login = false
	_plugin.login()

func _start_login_wait_timeout() -> void:
	if _login_wait_timer == null:
		_login_wait_timer = Timer.new()
		_login_wait_timer.one_shot = true
		_login_wait_timer.timeout.connect(_on_login_wait_timeout)
		add_child(_login_wait_timer)
	_login_wait_timer.start(5.0)

func _stop_login_wait_timeout() -> void:
	if _login_wait_timer:
		_login_wait_timer.stop()

func _on_login_wait_timeout() -> void:
	if _pending_login:
		_pending_login = false
		_should_poll_init = false
		print("TapTapManager: SDK init timed out while waiting for queued login")
		login_failed.emit("TapTap SDK 初始化超时，请重试")

func _pc_login() -> void:
	if not _pc_plugin or not _is_sdk_initialized:
		if OS.is_debug_build():
			print("TapTapManager [PC]: SDK not initialized, falling back to mock login")
			_mock_login_fallback()
		else:
			login_failed.emit("TapTap PC SDK not initialized")
		return
	var result = _pc_plugin.login("public_profile")
	print("TapTapManager [PC]: TapUser_AsyncAuthorize result=%d" % result)
	match result:
		1:
			print("TapTapManager [PC]: Login request sent, waiting for authorization callback...")
		2:
			if OS.is_debug_build():
				print("TapTapManager [PC]: Login request failed, falling back to mock login")
				_mock_login_fallback()
			else:
				login_failed.emit("Login request failed")
		3:
			push_warning("TapTapManager [PC]: Login already in progress")
		0:
			if OS.is_debug_build():
				print("TapTapManager [PC]: Login unknown error, falling back to mock login")
				_mock_login_fallback()
			else:
				login_failed.emit("Login unknown error, SDK may not be initialized")

func _mock_login_fallback() -> void:
	print("TapTapManager [PC]: Using mock login for development testing")
	_pc_mode = false
	_mock_mode = true
	_is_sdk_initialized = true
	get_tree().create_timer(1.0).timeout.connect(_mock_login_success)

func _on_pc_login_success(user_json: String) -> void:
	var json = JSON.new()
	if json.parse(user_json) == OK and json.data is Dictionary:
		var auth_data = json.data
		_user_info = {
			"name": "",
			"avatar": "",
			"user_id": "",
			"openid": _pc_plugin.get_open_id() if _pc_plugin else "",
			"token_type": auth_data.get("token_type", ""),
			"kid": auth_data.get("kid", ""),
			"mac_key": auth_data.get("mac_key", ""),
			"mac_algorithm": auth_data.get("mac_algorithm", ""),
			"scope": auth_data.get("scope", ""),
		}
	else:
		_user_info = {"openid": _pc_plugin.get_open_id() if _pc_plugin else ""}
	_is_logged_in = true
	_login_time = Time.get_ticks_msec() / 1000.0
	_sdk_api_ready = false
	if _api_ready_timer == null:
		_api_ready_timer = Timer.new()
		_api_ready_timer.one_shot = true
		_api_ready_timer.timeout.connect(_on_api_ready)
		add_child(_api_ready_timer)
	_api_ready_timer.start(1.0)
	login_success.emit(_user_info)

func logout() -> void:
	if _pc_mode:
		_is_logged_in = false
		_user_info = {}
		_reported_tapdb_user = ""
		print("TapTapManager [PC]: Logout")
		logout_finished.emit()
		return
	if _mock_mode:
		_is_logged_in = false
		_user_info = {}
		_reported_tapdb_user = ""
		print("TapTapManager [MOCK]: Logout")
		logout_finished.emit()
		return
	if not _plugin or not _is_logged_in:
		return
	_plugin.logout()

func is_logged_in() -> bool:
	return _is_logged_in

func is_sdk_logged_in() -> bool:
	if _pc_mode:
		return _is_logged_in
	if _mock_mode:
		return _is_logged_in
	if not _plugin:
		return false
	if not _is_sdk_initialized:
		return false
	return _plugin.isUserLoggedIn()

func check_login_state() -> bool:
	if _pc_mode:
		return _is_logged_in
	if _mock_mode:
		return _is_logged_in
	if not _plugin:
		_is_logged_in = false
		return false
	if not _is_logged_in:
		return false
	if _login_time > 0.0 and (Time.get_ticks_msec() / 1000.0 - _login_time) < 10.0:
		return true
	var sdk_logged_in = _plugin.isUserLoggedIn()
	if not sdk_logged_in:
		print("TapTapManager: SDK session expired, updating login state")
		_is_logged_in = false
		_user_info = {}
		_login_time = 0.0
	return _is_logged_in

func get_user_info() -> Dictionary:
	return _user_info

func get_user_name() -> String:
	return _user_info.get("name", "")

func get_user_avatar() -> String:
	return _user_info.get("avatar", "")

func get_user_id() -> String:
	return _user_info.get("user_id", "")

func get_display_user_id() -> String:
	if _pc_mode:
		if _pc_plugin:
			return _pc_plugin.get_open_id()
		return ""
	if _mock_mode:
		if _is_logged_in:
			return _user_info.get("openid", "mock_openid_001")
		return ""
	if not _plugin:
		return ""
	if not _is_sdk_initialized:
		return ""
	return _plugin.getDisplayUserId()

func get_current_user_info() -> Dictionary:
	if _pc_mode:
		if _pc_plugin:
			var openid = _pc_plugin.get_open_id()
			if not openid.is_empty():
				return {"openid": openid, "name": "", "avatar": "", "user_id": openid}
		return {}
	if _mock_mode:
		if _is_logged_in:
			return _user_info
		return {}
	if not _plugin:
		return {}
	if not _is_sdk_initialized:
		return {}
	if not _plugin.has_method("getCurrentUserInfo"):
		return {}
	var json_str = _plugin.getCurrentUserInfo()
	if json_str.is_empty():
		return {}
	var json = JSON.new()
	if json.parse(json_str) != OK:
		return {}
	if json.data is Dictionary:
		return json.data
	return {}

func init_anti_addiction(client_id: String) -> void:
	if _pc_mode:
		if not _is_sdk_initialized:
			return
		_pc_plugin.enable_anti_addiction()
		print("TapTapManager [PC]: Anti-addiction enabled")
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Anti-addiction initialized with client_id=%s" % client_id)
		return
	if not _plugin:
		push_warning("TapTapManager: Plugin not available for anti-addiction init")
		return
	_plugin.initAntiAddiction(client_id)

func check_anti_addiction() -> void:
	if _pc_mode:
		if not _is_sdk_initialized:
			return
		_pc_plugin.ensure_real_name()
		print("TapTapManager [PC]: Real name verification requested")
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Anti-addiction check, simulating code=500 (LOGIN_SUCCESS) in 1s...")
		get_tree().create_timer(1.0).timeout.connect(_mock_anti_addiction_success)
		return
	if _plugin and _is_sdk_initialized:
		_plugin.checkAntiAddiction()

func _on_pc_real_name_result(status: int, error: String) -> void:
	match status:
		1:
			anti_addiction_callback.emit("500", "LOGIN_SUCCESS")
		2:
			login_canceled.emit()
		3:
			anti_addiction_callback.emit("1100", "Real name verification failed: " + error)
		_:
			anti_addiction_callback.emit("500", "LOGIN_SUCCESS")

func _on_pc_compliance_actions(actions_json: String) -> void:
	var json = JSON.new()
	if json.parse(actions_json) == OK and json.data is Array:
		for action in json.data:
			var action_type = action.get("action_type", 0)
			var title = action.get("title", "")
			var description = action.get("description", "")
			match action_type:
				1:
					if not title.is_empty():
						print("TapTapManager [PC]: 防沉迷提示: %s" % title)
				2:
					print("TapTapManager [PC]: 游戏时长提醒: %s" % description)
				3:
					print("TapTapManager [PC]: 游戏时间已到，3 秒后退出")
					get_tree().create_timer(3.0).timeout.connect(func(): get_tree().quit())

func exit_anti_addiction() -> void:
	if _pc_mode:
		print("TapTapManager [PC]: Anti-addiction exited")
		anti_addiction_callback.emit("1000", "EXITED")
		return
	if _mock_mode:
		print("TapTapManager [MOCK]: Anti-addiction exited")
		anti_addiction_callback.emit("1000", "EXITED")
		return
	if _plugin:
		_plugin.exitAntiAddiction()

func check_update() -> void:
	if _pc_mode:
		update_check_result.emit(false, "")
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Update check, simulating no update in 1s...")
		get_tree().create_timer(1.0).timeout.connect(_mock_no_update)
		return
	if _plugin:
		_plugin.checkUpdate()

func init_update(client_id: String, client_token: String) -> void:
	if _pc_mode:
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Update module initialized with client_id=%s" % client_id)
		return
	if not _plugin:
		push_warning("TapTapManager: Plugin not available for update init")
		return
	_plugin.initUpdate(client_id, client_token)

func init_cloud_save() -> void:
	if _pc_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [PC]: Cloud save ready (no separate init needed)")
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Cloud save initialized")
		return
	if not _plugin:
		push_warning("TapTapManager: Plugin not available for cloud save init")
		return
	_plugin.initCloudSave()
	if not _current_archive_id.is_empty() and _plugin.has_method("setCurrentArchiveId"):
		_plugin.setCurrentArchiveId(_current_archive_id)
		print("TapTapManager: Restored archiveId=%s" % _current_archive_id)

func save_to_cloud(save_data: String, summary: String) -> void:
	if _pc_mode:
		_pc_save_to_cloud(save_data, summary)
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Cloud save, dataLen=%d summary=%s" % [save_data.length(), summary])
		get_tree().create_timer(1.0).timeout.connect(_mock_cloud_save_success)
		return
	if not _plugin:
		push_warning("TapTapManager: Plugin not available for cloud save")
		return
	if not _sdk_api_ready:
		print("TapTapManager: SDK API not ready, deferring cloud save")
		return
	_plugin.saveToCloud(save_data, summary)

func _pc_save_to_cloud(save_data: String, summary: String) -> void:
	if not _pc_plugin or not _is_sdk_initialized:
		return
	var temp_path = OS.get_user_data_dir() + "/cloud_save_temp.dat"
	var file = FileAccess.open(temp_path, FileAccess.WRITE)
	if not file:
		push_warning("TapTapManager [PC]: Failed to write temp cloud save file")
		return
	file.store_string(save_data)
	file.close()
	if _current_archive_id.is_empty():
		_pc_plugin.create_cloud_save("Game Save", summary, "", 0, temp_path, "")
	else:
		_pc_plugin.update_cloud_save(_current_archive_id, "Game Save", summary, "", 0, temp_path, "")

func load_cloud_save_list() -> void:
	if _pc_mode:
		if not _pc_plugin or not _is_sdk_initialized:
			return
		_pc_plugin.load_cloud_save_list()
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Loading cloud save list...")
		get_tree().create_timer(1.0).timeout.connect(_mock_cloud_save_list)
		return
	if not _plugin:
		return
	if not _sdk_api_ready:
		print("TapTapManager: SDK API not ready, deferring cloud save list load")
		return
	_plugin.loadCloudSaveList()

func load_cloud_save_data(archive_id: String, file_id: String) -> void:
	if _pc_mode:
		if not _pc_plugin or not _is_sdk_initialized:
			return
		_pc_plugin.load_cloud_save_data(archive_id, file_id)
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Loading cloud save data...")
		get_tree().create_timer(1.0).timeout.connect(_mock_cloud_save_data)
		return
	if not _plugin:
		return
	_plugin.loadCloudSaveData(archive_id, file_id)

func delete_cloud_save(archive_id: String) -> void:
	if _pc_mode:
		if not _pc_plugin or not _is_sdk_initialized:
			return
		_pc_plugin.delete_cloud_save(archive_id)
		return
	if _mock_mode:
		print("TapTapManager [MOCK]: Cloud save deleted")
		cloud_save_result.emit("deleted", archive_id)
		return
	if not _plugin:
		return
	_plugin.deleteCloudSave(archive_id)

func is_game_owned() -> bool:
	if _pc_mode and _pc_plugin:
		return _pc_plugin.is_game_owned()
	return true

func is_dlc_owned(dlc_id: String) -> bool:
	if _pc_mode and _pc_plugin:
		return _pc_plugin.is_dlc_owned(dlc_id)
	return false

func show_dlc_store(dlc_id: String) -> void:
	if _pc_mode and _pc_plugin:
		_pc_plugin.show_dlc_store(dlc_id)

func unlock_achievement(achievement_id: String) -> void:
	if _pc_mode and _pc_plugin and _is_sdk_initialized:
		_pc_plugin.unlock_achievement(achievement_id)
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Achievement unlocked: %s" % achievement_id)
		return
	if _plugin and _is_sdk_initialized:
		_plugin.unlockAchievement(achievement_id)

func increment_achievement(achievement_id: String, steps: int) -> void:
	if _pc_mode and _pc_plugin and _is_sdk_initialized:
		_pc_plugin.increment_achievement(achievement_id, steps)
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Achievement incremented: %s +%d" % [achievement_id, steps])
		return
	# Android 真机：TapTap 成就 SDK 暂不支持 increment，使用 growSteps 近似实现
	if _plugin and _is_sdk_initialized and _plugin.has_method("growAchievementSteps"):
		_plugin.growAchievementSteps(achievement_id, steps)

func show_achievements() -> void:
	if _pc_mode and _pc_plugin and _is_sdk_initialized:
		_pc_plugin.show_achievements()
		return
	if _mock_mode:
		return
	if _plugin and _is_sdk_initialized:
		_plugin.showAchievementPage()

func init_achievements() -> void:
	if _pc_mode:
		# PC 模式下成就由 PC 插件自行初始化
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Achievement initialized")
		return
	if _plugin and _is_sdk_initialized:
		_plugin.initAchievement()

# ===== TapDB 数据统计 =====
# 获取稳定持久的游客账号 ID（未登录用户以此作为活跃数据标识）。
# 优先用系统唯一设备 ID，否则生成随机 ID 并落盘保证跨会话稳定。
func _get_guest_account_id() -> String:
	var path := "user://taptap_guest_id"
	if FileAccess.file_exists(path):
		var f := FileAccess.open(path, FileAccess.READ)
		if f:
			var existing := f.get_as_text().strip_edges()
			f.close()
			if not existing.is_empty():
				return existing
	var new_id := ""
	var uid := OS.get_unique_id()
	if not uid.is_empty():
		new_id = "guest_%s" % uid
	else:
		var rng := RandomNumberGenerator.new()
		rng.randomize()
		new_id = "guest_%d_%08x" % [Time.get_unix_time_from_system(), rng.randi()]
	var wf := FileAccess.open(path, FileAccess.WRITE)
	if wf:
		wf.store_string(new_id)
		wf.close()
	return new_id

# 供 main_menu 在“以游客身份进入游戏”时上报游客账号（仅未登录会话）
func get_guest_account_id() -> String:
	return _get_guest_account_id()

# 统一上报 TapDB 账号。
# 只在「已登录」时才自动上报真实账号（登录成功/缓存登录均走此路径）；
# 未登录时不在此处上报游客 ID，避免玩家登录后又出现 guest_xxx 的重复 user_login。
# 游客 ID 仅在玩家真正以游客身份进入游戏时由 main_menu 主动 set_user。
func _report_tapdb_account() -> void:
	if _pc_mode or _mock_mode or not _plugin or not _is_sdk_initialized:
		return
	if not _is_logged_in:
		return
	set_user(_resolve_tapdb_user_id())

# 供外部在"缓存登录完成后"等时机补报账号（此时 _is_logged_in 才为 true，sdk_initialized 已先触发过）。
func report_current_account() -> void:
	_report_tapdb_account()

# 解析用于 TapDB 上报的账号 ID。
# TapDB 事件必须携带合法用户标识，否则会被判为"用户或设备标识无效"整包拒收（埋点入库失败）。
# 优先级: TapTap openid(推荐, 登录用户) > 插件 user_id > 持久化游客 ID。
func _resolve_tapdb_user_id() -> String:
	for cand in _tapdb_user_id_candidates():
		var id := str(cand).strip_edges()
		if not id.is_empty() and id.length() <= 200:
			return id
	return _get_guest_account_id()

func _tapdb_user_id_candidates() -> Array:
	var cands: Array = []
	if _is_logged_in:
		cands.append(_user_info.get("openid", ""))
		cands.append(_user_info.get("open_id", ""))
		cands.append(_user_info.get("user_id", ""))
		cands.append(_user_info.get("uid", ""))
	# 即使未走完本游戏登录流程，设备上可能已存在 TapTap 会话（缓存登录/游客）。
	# 优先补取原生 SDK 返回的真实账号标识（openid/unionid/userId），让 TapDB 以
	# 有效账号入库，而不是仅靠游客 ID（否则账号维度的活跃数据仍会因标识无效被拒）。
	if _plugin and _is_sdk_initialized:
		var info := get_current_user_info()
		if not info.is_empty():
			cands.append(info.get("openid", ""))
			cands.append(info.get("open_id", ""))
			cands.append(info.get("unionid", ""))
			cands.append(info.get("userId", ""))
			cands.append(info.get("user_id", ""))
		if _plugin.has_method("getDisplayUserId"):
			cands.append(_plugin.getDisplayUserId())
	if _pc_plugin:
		cands.append(_pc_plugin.get_open_id())
	return cands

# 设置账号 ID，上报 user_login 事件，用于 TapTap 后台活跃数据统计
func set_user(user_id: String) -> void:
	user_id = user_id.strip_edges()
	# 同一账号重复上报会触发重复 user_login（每个账号在 users 表重复建档），本会话内去重
	if user_id.is_empty() or user_id == _reported_tapdb_user:
		return
	_reported_tapdb_user = user_id
	if _pc_mode:
		print("TapTapManager [PC]: set_user skipped (no TapDB on PC)")
		return
	if _mock_mode:
		print("TapTapManager [MOCK]: set_user %s" % user_id)
		return
	if _plugin and _is_sdk_initialized:
		_plugin.setUser(user_id)
		print("TapTapManager: TapDB setUser(%s)" % user_id)

# 清除账号 ID（登出时调用）
func clear_user() -> void:
	_reported_tapdb_user = ""
	if _pc_mode:
		return
	if _mock_mode:
		print("TapTapManager [MOCK]: clear_user")
		return
	if _plugin and _is_sdk_initialized:
		_plugin.clearUser()

# 上报自定义事件（TapDB TapTapEvent.logEvent）。
# 需先在 TapDB 后台"配置 -> 事件管理"中登记事件与属性（数值型属性才支持求和/均值/去重等分析）。
func track_event(event_name: String, properties: Dictionary = {}) -> void:
	# 注意：不能用 _plugin.has_method("trackEvent") 来检查 Java 插件方法是否存在——
	# has_method 查询的是 Godot 侧 ClassDB 方法表，而 Android 插件方法通过
	# JavaObject::callp 反射兜底调用，has_method 对其永远返回 false（会误判为"旧 AAR"）。
	# 与 unlockAchievement/setUser 等一致，直接调用即可，Kotlin 侧缺该方法时会自行兜底。
	if _pc_mode or _mock_mode or not _plugin or not _is_sdk_initialized:
		return
	print("TapTapManager: track_event(%s) -> plugin.trackEvent" % event_name)
	_plugin.trackEvent(event_name, JSON.stringify(properties))

func _on_pc_system_state_changed(state: int) -> void:
	match state:
		1:
			print("TapTapManager [PC]: TapTap client online")
		2:
			print("TapTapManager [PC]: TapTap client offline, game ownership checks may be stale")
		3:
			print("TapTapManager [PC]: TapTap client shutdown, saving and exiting")
			get_tree().quit()

func _on_pc_game_playable_changed(is_playable: bool) -> void:
	if not is_playable:
		print("TapTapManager [PC]: 游戏所有权状态变更，请确认您仍拥有该游戏")

func _on_pc_dlc_playable_changed(dlc_id: String, is_playable: bool) -> void:
	print("TapTapManager [PC]: DLC %s playable: %s" % [dlc_id, str(is_playable)])

func _on_pc_cloud_save_list(archives_json: String) -> void:
	var json = JSON.new()
	if json.parse(archives_json) == OK and json.data is Array:
		var archives = []
		for save in json.data:
			archives.append({
				"archiveId": save.get("uuid", ""),
				"fileId": save.get("file_id", ""),
				"name": save.get("name", ""),
				"summary": save.get("summary", ""),
				"playtime": save.get("playtime", 0),
				"modified_time": save.get("modified_time", 0),
			})
		if not archives.is_empty() and _current_archive_id.is_empty():
			_current_archive_id = archives[0].get("archiveId", "")
			_current_archive_file_id = archives[0].get("fileId", "")
			if not _current_archive_id.is_empty():
				archive_id_updated.emit(_current_archive_id)
		var result_json = JSON.stringify({"archives": archives})
		cloud_save_list.emit(result_json)
	else:
		cloud_save_list.emit('{"archives":[]}')

func _on_pc_cloud_save_created(save_json: String) -> void:
	var json = JSON.new()
	if json.parse(save_json) == OK and json.data is Dictionary:
		_current_archive_id = json.data.get("uuid", "")
		_current_archive_file_id = json.data.get("file_id", "")
		archive_id_updated.emit(_current_archive_id)
	cloud_save_result.emit("created", _current_archive_id)

func _on_pc_cloud_save_updated(save_json: String) -> void:
	var json = JSON.new()
	if json.parse(save_json) == OK and json.data is Dictionary:
		_current_archive_id = json.data.get("uuid", "")
		_current_archive_file_id = json.data.get("file_id", "")
		archive_id_updated.emit(_current_archive_id)
	cloud_save_result.emit("updated", _current_archive_id)

func _on_pc_cloud_save_deleted(uuid: String) -> void:
	if _current_archive_id == uuid:
		_current_archive_id = ""
		_current_archive_file_id = ""
		archive_id_updated.emit("")
	cloud_save_result.emit("deleted", uuid)

func _on_pc_cloud_save_data(data: String, _size: int) -> void:
	cloud_save_data.emit(data)

func _on_pc_achievement_unlocked(achievement_json: String) -> void:
	print("TapTapManager [PC]: Achievement unlocked: %s" % achievement_json)

func _on_pc_achievement_incremented(achievement_json: String) -> void:
	print("TapTapManager [PC]: Achievement incremented: %s" % achievement_json)

func _mock_login_success() -> void:
	var mock_user = {
		"name": "MockPlayer",
		"avatar": "",
		"user_id": "mock_user_001",
		"openid": "mock_openid_001",
	}
	_user_info = mock_user
	_is_logged_in = true
	_login_time = Time.get_ticks_msec() / 1000.0
	print("TapTapManager [MOCK]: Login success - %s" % str(mock_user))
	login_success.emit(mock_user)

func _mock_anti_addiction_success() -> void:
	print("TapTapManager [MOCK]: Anti-addiction callback code=500 (LOGIN_SUCCESS)")
	anti_addiction_callback.emit("500", "LOGIN_SUCCESS")

func _mock_no_update() -> void:
	print("TapTapManager [MOCK]: No update available")
	update_check_result.emit(false, "")

func _mock_cloud_save_success() -> void:
	print("TapTapManager [MOCK]: Cloud save success")
	cloud_save_result.emit("created", "mock_archive_id")

func _mock_cloud_save_list() -> void:
	print("TapTapManager [MOCK]: Cloud save list empty")
	cloud_save_list.emit('{"archives":[]}')

func _mock_cloud_save_data() -> void:
	print("TapTapManager [MOCK]: Cloud save data (empty)")
	cloud_save_data.emit("")

func _on_login_success(user_json: String) -> void:
	var json = JSON.new()
	if json.parse(user_json) == OK and json.data is Dictionary:
		_user_info = json.data
	_is_logged_in = true
	_login_time = Time.get_ticks_msec() / 1000.0
	_sdk_api_ready = false
	if _api_ready_timer == null:
		_api_ready_timer = Timer.new()
		_api_ready_timer.one_shot = true
		_api_ready_timer.timeout.connect(_on_api_ready)
		add_child(_api_ready_timer)
	_api_ready_timer.start(1.0)
	var resolved_uid := _resolve_tapdb_user_id()
	# 上报 TapDB user_login 事件，用于后台活跃数据统计
	set_user(resolved_uid)
	login_success.emit(_user_info)

func _on_api_ready() -> void:
	_sdk_api_ready = true
	print("TapTapManager: SDK API ready, triggering pending cloud save")
	# SDK 数据接口就绪后补报一次 TapDB 账号（覆盖初始化后/登录后时序差异）
	_report_tapdb_account()
	sdk_api_ready.emit()
	# 用户登录后初始化成就数据（TapTap 成就 SDK 要求登录后调用 initData）
	init_achievements()

func _on_login_failed(error: String) -> void:
	print("TapTapManager: Login failed: %s" % error)
	if _pc_mode and OS.is_debug_build():
		print("TapTapManager [PC]: Login callback failed, falling back to mock login")
		_mock_login_fallback()
		return
	login_failed.emit(error)

func _on_login_canceled() -> void:
	print("TapTapManager: Login canceled by user")
	if _pc_mode and OS.is_debug_build():
		print("TapTapManager [PC]: Login canceled, falling back to mock login")
		_mock_login_fallback()
		return
	login_canceled.emit()

func _on_logout_finished() -> void:
	_is_logged_in = false
	_user_info = {}
	_login_time = 0.0
	_reported_tapdb_user = ""
	# 清除 TapDB 账号 ID
	clear_user()
	logout_finished.emit()

func _on_anti_addiction_callback(code: String, message: String) -> void:
	anti_addiction_callback.emit(code, message)

func _on_update_available(info_json: String) -> void:
	var json = JSON.new()
	if json.parse(info_json) == OK and json.data is Dictionary:
		update_available.emit(json.data)

func _on_cloud_save_result(action: String, data: String) -> void:
	match action:
		"created", "updated":
			_current_archive_id = data
			archive_id_updated.emit(data)
		"deleted":
			if _current_archive_id == data:
				_current_archive_id = ""
				archive_id_updated.emit("")
	cloud_save_result.emit(action, data)

func _on_cloud_save_list(archives_json: String) -> void:
	if not _current_archive_id.is_empty():
		pass
	elif not archives_json.is_empty():
		var json = JSON.new()
		if json.parse(archives_json) == OK and json.data is Dictionary:
			var archives = json.data.get("archives", [])
			if archives is Array and not archives.is_empty():
				_current_archive_id = archives[0].get("archiveId", "")
				if not _current_archive_id.is_empty():
					archive_id_updated.emit(_current_archive_id)
	cloud_save_list.emit(archives_json)

func _on_cloud_save_data(save_json: String) -> void:
	cloud_save_data.emit(save_json)

func _on_plugin_log(message: String) -> void:
	print("[TapTapPlugin] %s" % message)
	plugin_log.emit(message)

func init_leaderboard() -> void:
	if _pc_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [PC]: Leaderboard ready (via OpenAPI)")
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Leaderboard initialized")
		return
	if not _plugin:
		push_warning("TapTapManager: Plugin not available for leaderboard init")
		return
	_plugin.initLeaderboard()

func submit_leaderboard_score(leaderboard_id: String, score: int) -> void:
	if _pc_mode:
		_pc_submit_leaderboard_score(leaderboard_id, score)
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Leaderboard score submitted id=%s score=%d" % [leaderboard_id, score])
		get_tree().create_timer(0.5).timeout.connect(func():
			leaderboard_result.emit("0", "submit_success")
		)
		return
	if not _plugin:
		return
	if not _sdk_api_ready:
		return
	_plugin.submitLeaderboardScore(leaderboard_id, score)

func load_leaderboard_scores(leaderboard_id: String, collection: String = "PUBLIC", page: String = "") -> void:
	if _pc_mode:
		_pc_load_leaderboard_scores(leaderboard_id, collection, page)
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Loading leaderboard scores id=%s" % leaderboard_id)
		get_tree().create_timer(1.0).timeout.connect(func():
			leaderboard_scores.emit('{"leaderboard":{"id":"%s","name":"mock"},"scores":[],"nextPage":""}' % leaderboard_id)
		)
		return
	if not _plugin:
		return
	if not _sdk_api_ready:
		return
	_plugin.loadLeaderboardScores(leaderboard_id, collection, page)

func load_current_user_score(leaderboard_id: String, collection: String = "PUBLIC") -> void:
	if _pc_mode:
		_pc_load_current_user_score(leaderboard_id, collection)
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Loading current user score id=%s" % leaderboard_id)
		get_tree().create_timer(1.0).timeout.connect(func():
			leaderboard_user_score.emit('{"rank":"0","rankDisplay":"","score":"0","scoreDisplay":"","user":{"name":"MockPlayer","openid":"mock","avatar":""}}')
		)
		return
	if not _plugin:
		return
	if not _sdk_api_ready:
		return
	_plugin.loadCurrentUserScore(leaderboard_id, collection)

func _on_leaderboard_result(code: String, message: String) -> void:
	leaderboard_result.emit(code, message)

func _on_leaderboard_scores(scores_json: String) -> void:
	leaderboard_scores.emit(scores_json)

func _on_leaderboard_user_score(score_json: String) -> void:
	leaderboard_user_score.emit(score_json)

func init_friends() -> void:
	if _pc_mode:
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Friends module initialized")
		return
	if not _plugin:
		print("TapTapManager: Plugin not available for friends init")
		return
	_plugin.initFriends()

func request_runtime_permissions() -> void:
	if _pc_mode:
		permissions_result.emit("granted")
		return
	if _mock_mode:
		permissions_result.emit("granted")
		return
	if not _plugin:
		permissions_result.emit("no_plugin")
		return
	if not _plugin.has_method("requestRuntimePermissions"):
		permissions_result.emit("not_supported")
		return
	_plugin.requestRuntimePermissions()

func get_friends_list(next_page_token: String = "") -> void:
	if _pc_mode:
		return
	if _mock_mode:
		if not _is_sdk_initialized:
			return
		print("TapTapManager [MOCK]: Getting friends list...")
		get_tree().create_timer(1.0).timeout.connect(func():
			friends_list.emit('{"friends":[{"openid":"mock_friend_001","name":"MockFriend1","avatar":""},{"openid":"mock_friend_002","name":"MockFriend2","avatar":""}],"nextPageToken":""}')
		)
		return
	if not _plugin:
		return
	_plugin.getFriendsList(next_page_token)

func _on_friends_list(friends_json: String) -> void:
	if not friends_json.is_empty():
		var json = JSON.new()
		if json.parse(friends_json) == OK and json.data is Dictionary:
			var friends = json.data.get("friends", [])
			var next_page = json.data.get("nextPageToken", "")
			print("TapTapManager: Friends list received - count=%d nextPage=%s" % [friends.size(), next_page])
			for friend in friends:
				print("  Friend: name=%s openid=%s avatar=%s" % [friend.get("name", ""), friend.get("openid", ""), friend.get("avatar", "")])
		else:
			print("TapTapManager: Friends list parse error")
	else:
		print("TapTapManager: Friends list empty or error")
	friends_list.emit(friends_json)

func _on_permissions_result(result: String) -> void:
	print("TapTapManager: Runtime permissions result: %s" % result)
	permissions_result.emit(result)

func _pc_submit_leaderboard_score(leaderboard_id: String, score: int) -> void:
	if not _is_sdk_initialized or not _is_logged_in:
		return
	print("TapTapManager [PC]: Leaderboard score submitted id=%s score=%d (local only)" % [leaderboard_id, score])
	leaderboard_result.emit("0", "submit_success")

func _pc_load_leaderboard_scores(_leaderboard_id: String, _collection: String, _page: String) -> void:
	if not _is_sdk_initialized or not _is_logged_in:
		return
	print("TapTapManager [PC]: Leaderboard data not available on PC (SDK does not support leaderboard API)")
	leaderboard_scores.emit('{"leaderboard":{"id":"%s"},"scores":[],"nextPage":""}' % _leaderboard_id)

func _pc_load_current_user_score(_leaderboard_id: String, _collection: String) -> void:
	if not _is_sdk_initialized or not _is_logged_in:
		return
	var openid = get_display_user_id()
	var score = 0  # 游戏层可自行接入本地分数统计并覆盖此值
	print("TapTapManager [PC]: Local leaderboard score: %d" % score)
	leaderboard_user_score.emit('{"rank":"0","rankDisplay":"","score":"%d","scoreDisplay":"%d","user":{"name":"","openid":"%s","avatar":""}}' % [score, score, openid])
