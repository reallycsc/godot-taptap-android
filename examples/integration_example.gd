extends Node

const CLIENT_ID: String = "your_client_id"
const CLIENT_TOKEN: String = "your_client_token"
const AD_MEDIA_ID: String = "your_media_id"
const AD_MEDIA_KEY: String = "your_media_key"
const AD_REWARDED_SPACE_ID: String = "your_space_id"
const AD_TAP_CLIENT_ID: String = "your_tap_client_id"

func _ready() -> void:
	TapTapManager.sdk_initialized.connect(_on_sdk_initialized)
	TapTapManager.login_success.connect(_on_login_success)
	TapTapManager.login_failed.connect(_on_login_failed)
	TapTapManager.login_canceled.connect(_on_login_canceled)
	TapTapManager.logout_finished.connect(_on_logout_finished)
	TapTapManager.anti_addiction_callback.connect(_on_anti_addiction)
	TapTapManager.cloud_save_result.connect(_on_cloud_save_result)
	TapTapManager.cloud_save_list.connect(_on_cloud_save_list)
	TapTapManager.cloud_save_data.connect(_on_cloud_save_data)
	TapTapManager.archive_id_updated.connect(_on_archive_id_updated)
	TapTapManager.leaderboard_result.connect(_on_leaderboard_result)
	TapTapManager.friends_list.connect(_on_friends_list)

	AdManager.ad_initialized.connect(_on_ad_initialized)
	AdManager.rewarded_complete.connect(_on_ad_rewarded)
	AdManager.rewarded_close.connect(_on_ad_close)
	AdManager.rewarded_load_failed.connect(_on_ad_load_failed)

	TapTapManager.init_sdk(CLIENT_ID, CLIENT_TOKEN, "")

func _on_sdk_initialized() -> void:
	print("Example: TapTap SDK initialized")
	TapTapManager.init_anti_addiction(CLIENT_ID)
	TapTapManager.init_cloud_save()
	TapTapManager.init_leaderboard()
	TapTapManager.init_friends()

	AdManager.configure(AD_MEDIA_ID, AD_MEDIA_KEY, AD_TAP_CLIENT_ID)
	AdManager.init_ad()

func _on_login_success(user_info: Dictionary) -> void:
	print("Example: Login success - %s" % str(user_info))
	TapTapManager.check_anti_addiction()

func _on_login_failed(error: String) -> void:
	print("Example: Login failed - %s" % error)

func _on_login_canceled() -> void:
	print("Example: Login canceled")

func _on_logout_finished() -> void:
	print("Example: Logout finished")

func _on_anti_addiction(code: String, message: String) -> void:
	print("Example: Anti-addiction code=%s msg=%s" % [code, message])
	match code:
		"500":
			pass
		"1030":
			get_tree().quit()

func _on_cloud_save_result(action: String, data: String) -> void:
	print("Example: Cloud save %s - %s" % [action, data])

func _on_cloud_save_list(archives_json: String) -> void:
	print("Example: Cloud save list - %s" % archives_json)

func _on_cloud_save_data(save_json: String) -> void:
	print("Example: Cloud save data received")

func _on_archive_id_updated(archive_id: String) -> void:
	print("Example: Archive ID updated - %s" % archive_id)

func _on_leaderboard_result(code: String, message: String) -> void:
	print("Example: Leaderboard result code=%s msg=%s" % [code, message])

func _on_friends_list(friends_json: String) -> void:
	print("Example: Friends list - %s" % friends_json)

func _on_ad_initialized(success: bool) -> void:
	print("Example: Ad initialized - %s" % str(success))

func _on_ad_rewarded(reward_info: String) -> void:
	print("Example: Ad rewarded - %s" % reward_info)

func _on_ad_close() -> void:
	print("Example: Ad closed")

func _on_ad_load_failed(reason: String) -> void:
	print("Example: Ad load failed - %s" % reason)

func _on_login_button_pressed() -> void:
	TapTapManager.login()

func _on_logout_button_pressed() -> void:
	TapTapManager.logout()

func _on_save_button_pressed() -> void:
	var save_data = JSON.stringify({"level": 1, "coins": 0})
	TapTapManager.save_to_cloud(save_data, "Game Save")

func _on_load_button_pressed() -> void:
	TapTapManager.load_cloud_save_list()

func _on_submit_score_button_pressed() -> void:
	TapTapManager.submit_leaderboard_score("your_leaderboard_id", 100)

func _on_watch_ad_button_pressed() -> void:
	if AdManager.is_loading():
		print("Ad is loading, please wait")
		return
	AdManager.load_rewarded_video(AD_REWARDED_SPACE_ID)
