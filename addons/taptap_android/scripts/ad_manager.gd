extends Node

signal ad_initialized(success: bool)
signal rewarded_loaded
signal rewarded_load_failed(reason: String)
signal rewarded_show
signal rewarded_complete(reward_type: String)
signal rewarded_skipped
signal rewarded_close
signal rewarded_error(reason: String)

var _plugin: Object = null
var _initialized: bool = false
var _mock_mode: bool = false
var _auto_show: bool = false
var _loading: bool = false
var _rewarded_space_id: String = ""

var _media_id: String = ""
var _media_key: String = ""
var _tap_client_id: String = ""

const REWARD_TYPE_COIN: String = "coin"
const REWARD_TYPE_HINT: String = "hint"
const REWARD_TYPE_LIFE: String = "life"

func _get_plugin_name() -> String:
	return "AdPlugin"

func _ready() -> void:
	_plugin = Engine.get_singleton(_get_plugin_name())
	if _plugin == null:
		print("AdManager: Plugin not available, using mock mode")
		_mock_mode = true
	else:
		_connect_signals()

func _connect_signals() -> void:
	_plugin.on_ad_initialized.connect(_on_ad_initialized)
	_plugin.on_rewarded_loaded.connect(_on_rewarded_loaded)
	_plugin.on_rewarded_load_failed.connect(_on_rewarded_load_failed)
	_plugin.on_rewarded_show.connect(_on_rewarded_show)
	_plugin.on_rewarded_complete.connect(_on_rewarded_complete)
	_plugin.on_rewarded_skipped.connect(_on_rewarded_skipped)
	_plugin.on_rewarded_close.connect(_on_rewarded_close)
	_plugin.on_rewarded_error.connect(_on_rewarded_error)

func configure(media_id: String, media_key: String, tap_client_id: String = "") -> void:
	_media_id = media_id
	_media_key = media_key
	_tap_client_id = tap_client_id

func init_ad() -> void:
	if _media_id.is_empty() or _media_key.is_empty():
		print("AdManager: Media ID or Key not configured, call configure() first")
		ad_initialized.emit(false)
		return
	if _mock_mode:
		print("AdManager [MOCK]: Ad initialized")
		_initialized = true
		ad_initialized.emit(true)
		return
	_plugin.initAd(_media_id, _media_key)

func request_permissions() -> void:
	if _mock_mode:
		print("AdManager [MOCK]: Permissions requested")
		return
	_plugin.requestAdPermissions()

func is_initialized() -> bool:
	return _initialized

func is_loading() -> bool:
	return _loading

func is_rewarded_loaded() -> bool:
	if _mock_mode:
		return true
	return _plugin.isRewardedVideoLoaded()

func load_rewarded_video(space_id: String) -> void:
	_rewarded_space_id = space_id
	if space_id.is_empty():
		push_warning("AdManager: Rewarded video space ID not configured")
		rewarded_load_failed.emit("space_id_empty")
		return
	_auto_show = true
	_loading = true
	if _mock_mode:
		print("AdManager [MOCK]: Loading rewarded video...")
		get_tree().create_timer(2.0).timeout.connect(func():
			rewarded_loaded.emit()
			show_rewarded_video()
		)
		return
	if not _initialized:
		print("AdManager: SDK not initialized, initializing first...")
		init_ad()
		await ad_initialized
		if not _initialized:
			_loading = false
			rewarded_load_failed.emit("sdk_init_failed")
			return
	_plugin.loadRewardedVideo(space_id)

func show_rewarded_video(reward_type: String = REWARD_TYPE_LIFE) -> void:
	if _mock_mode:
		print("AdManager [MOCK]: Showing rewarded video...")
		get_tree().create_timer(0.5).timeout.connect(func():
			rewarded_show.emit()
			rewarded_complete.emit(reward_type)
		)
		return
	if not _plugin.isRewardedVideoLoaded():
		print("AdManager: Rewarded video not loaded")
		rewarded_error.emit("not_loaded")
		return
	_plugin.showRewardedVideo()

func _on_ad_initialized(success: String) -> void:
	_initialized = success == "1"
	print("AdManager: SDK initialized=%s" % _initialized)
	if _initialized:
		request_permissions()
	ad_initialized.emit(_initialized)

func _on_rewarded_loaded() -> void:
	print("AdManager: Rewarded video loaded")
	_loading = false
	rewarded_loaded.emit()
	if _auto_show:
		_auto_show = false
		show_rewarded_video()

func _on_rewarded_load_failed(reason: String) -> void:
	print("AdManager: Rewarded video load failed: %s" % reason)
	_auto_show = false
	_loading = false
	rewarded_load_failed.emit(reason)

func _on_rewarded_show() -> void:
	print("AdManager: Rewarded video shown")
	_loading = false
	rewarded_show.emit()

func _on_rewarded_complete(reward_info: String) -> void:
	print("AdManager: Rewarded video complete: %s" % reward_info)
	rewarded_complete.emit(reward_info)

func _on_rewarded_skipped() -> void:
	print("AdManager: Rewarded video skipped")
	rewarded_skipped.emit()

func _on_rewarded_close() -> void:
	print("AdManager: Rewarded video closed")
	rewarded_close.emit()

func _on_rewarded_error(reason: String) -> void:
	print("AdManager: Rewarded video error: %s" % reason)
	rewarded_error.emit(reason)
