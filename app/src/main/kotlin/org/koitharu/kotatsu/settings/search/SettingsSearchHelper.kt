package org.koitharu.kotatsu.settings.search

import android.annotation.SuppressLint
import android.content.Context
import androidx.annotation.ArrayRes
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import dagger.Reusable
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.backup.local.ui.periodical.PeriodicalBackupSettingsFragment
import org.koitharu.kotatsu.core.LocalizedAppContext
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.settings.AppearanceSettingsFragment
import org.koitharu.kotatsu.settings.BackupSettingsFragment
import org.koitharu.kotatsu.settings.DownloadsSettingsFragment
import org.koitharu.kotatsu.settings.ProxySettingsFragment
import org.koitharu.kotatsu.settings.ReaderSettingsFragment
import org.koitharu.kotatsu.settings.ServicesSettingsFragment
import org.koitharu.kotatsu.settings.StorageAndNetworkSettingsFragment
import org.koitharu.kotatsu.settings.SuggestionsSettingsFragment
import org.koitharu.kotatsu.settings.about.AboutSettingsFragment
import org.koitharu.kotatsu.settings.appearance.PreviewSettingsFragment
import org.koitharu.kotatsu.settings.sources.ExtensionsSettingsFragment
import org.koitharu.kotatsu.settings.tracker.TrackerSettingsFragment
import org.koitharu.kotatsu.settings.userdata.storage.DataCleanupSettingsFragment
import org.koitharu.kotatsu.sync.SyncFeature
import javax.inject.Inject

@Reusable
@SuppressLint("RestrictedApi")
class SettingsSearchHelper @Inject constructor(
	@LocalizedAppContext private val context: Context,
) {

	/** Every option of the settings, so all of them can be found by the search. */
	fun inflatePreferences(): List<SettingsItem> {
		val result = ArrayList<SettingsItem>()

		fun section(@StringRes titleRes: Int, page: Class<out Fragment>, block: Section.() -> Unit) =
			Section(result, listOf(context.getString(titleRes)), page).block()

		section(R.string.appearance, AppearanceSettingsFragment::class.java) {
			group("Theme") {
				item(AppSettings.KEY_COLOR_THEME, R.string.color_theme)
				item(AppSettings.KEY_THEME, R.string.theme, words = listOf(R.string.black_dark_theme, R.string.black_dark_theme_summary), array = R.array.themes)
				item(AppSettings.KEY_APP_ICON, R.string.app_icon, R.string.app_icon_summary)
				item(AppSettings.KEY_APP_LOCALE, R.string.language)
				item(AppSettings.KEY_HIDE_STATUS_BAR, R.string.hide_status_bar, R.string.hide_status_bar_summary)
				item(AppSettings.KEY_UI_SCALE, R.string.ui_scale, words = listOf(R.string.ui_scale_smallest, R.string.ui_scale_smaller, R.string.ui_scale_default, R.string.ui_scale_larger, R.string.ui_scale_largest))
				item(AppSettings.KEY_HAPTIC_FEEDBACK, R.string.haptic_feedback, R.string.haptic_feedback_summary)
			}
			group(R.string.manga_list) {
				item(AppSettings.KEY_LIST_MODE, R.string.list_mode, array = R.array.list_modes)
				item(AppSettings.KEY_GRID_SIZE, R.string.grid_size)
				item(AppSettings.KEY_QUICK_FILTER, R.string.show_quick_filters, R.string.show_quick_filters_summary)
				item(AppSettings.KEY_REMEMBER_FILTERS, R.string.remember_filters, R.string.remember_filters_summary)
				item(AppSettings.KEY_LIST_CHECKPOINT, R.string.list_checkpoint_settings, R.string.list_checkpoint_settings_summary)
				item(AppSettings.KEY_PROGRESS_INDICATORS, R.string.show_reading_indicators)
				item(AppSettings.KEY_MANGA_LIST_BADGES, R.string.badges_in_lists, array = R.array.list_badges)
			}
			group(R.string.details) {
				item(AppSettings.KEY_COLLAPSE_DESCRIPTION, R.string.collapse_long_description)
				item(AppSettings.KEY_PAGES_TAB, R.string.show_pages_thumbs, R.string.show_pages_thumbs_summary)
				item(AppSettings.KEY_DETAILS_TAB, R.string.default_tab, array = R.array.details_tabs)
				item("details_appearance_nav", R.string.details_appearance, R.string.details_appearance_summary)
				group(R.string.details_appearance, PreviewSettingsFragment::class.java) {
					item(AppSettings.KEY_DETAILS_UI, R.string.details_ui, words = listOf(R.string.details_ui_compact, R.string.details_ui_expressive))
					item(AppSettings.KEY_DETAILS_BACKDROP, R.string.details_backdrop, R.string.details_backdrop_summary)
					item(AppSettings.KEY_DETAILS_BACKDROP_BLUR_AMOUNT, R.string.details_backdrop_blur)
				}
			}
			group(R.string.main_screen) {
				item(AppSettings.KEY_SEARCH_SUGGESTION_TYPES, R.string.search_suggestions)
				item(AppSettings.KEY_NAV_MAIN, R.string.main_screen_sections)
				item(AppSettings.KEY_MAIN_FAB, R.string.main_screen_fab, R.string.main_screen_fab_summary)
				item(AppSettings.KEY_NAV_LABELS, R.string.show_labels_in_navbar)
				item(AppSettings.KEY_NAV_LEGACY, R.string.use_legacy_navigation_bar, R.string.use_legacy_navigation_bar_summary)
				item(AppSettings.KEY_BAR_BLUR, R.string.bar_blur, R.string.bar_blur_summary)
				item(AppSettings.KEY_USE_SYSTEM_FONT, R.string.use_system_font, R.string.use_system_font_summary, text = listOf("font", "typeface", "google sans"))
				item(AppSettings.KEY_NAV_PINNED, R.string.pin_navigation_ui, R.string.pin_navigation_ui_summary)
				item(AppSettings.KEY_EXIT_CONFIRM, R.string.exit_confirmation, R.string.exit_confirmation_summary)
				item(AppSettings.KEY_SHORTCUTS, R.string.history_shortcuts, R.string.history_shortcuts_summary)
			}
			group(R.string.privacy) {
				item(AppSettings.KEY_PROTECT_APP, R.string.require_unlock, R.string.require_unlock_summary)
				item(AppSettings.KEY_PROTECT_APP_TIMEOUT, R.string.require_unlock_after)
				item(AppSettings.KEY_SCREENSHOTS_POLICY, R.string.screenshots_policy, array = R.array.screenshots_policy)
			}
		}

		SyncFeature.settingsFragmentClass?.let { sync ->
			section(R.string.google_drive_sync, sync) {
				if (!SyncFeature.IS_AVAILABLE) {
					item("sync_fdroid", R.string.google_drive_sync, R.string.sync_fdroid_summary)
					return@section
				}
				group(R.string.sync_account) {
					item("sync_sign_in", R.string.sync_sign_in, R.string.sync_sign_in_summary)
					item("sync_sign_out", R.string.sync_sign_out)
					item("sync_account", R.string.sync_account, words = listOf(R.string.sync_hide_email, R.string.sync_show_email))
				}
				group(R.string.sync_section_sync) {
					item("sync_now", R.string.sync_now, words = listOf(R.string.sync_up_to_date, R.string.sync_never, R.string.sync_syncing), text = listOf("last synced"))
					item(
						"sync_what",
						R.string.sync_what,
						words = listOf(R.string.sync_content_favourites, R.string.sync_content_history, R.string.sync_content_bookmarks, R.string.sync_content_feed, R.string.sync_content_tracking, R.string.sync_content_stats, R.string.sync_content_settings, R.string.sync_content_covers),
						text = listOf("extension stores", "repositories", "pinned sources"),
					)
				}
				group(R.string.advanced) {
					item("sync_frequency", R.string.sync_frequency, words = listOf(R.string.sync_freq_off, R.string.sync_freq_6h, R.string.sync_freq_12h, R.string.sync_freq_daily, R.string.sync_freq_weekly))
					item("sync_wifi_only", R.string.sync_wifi_only)
					item("sync_delete_data", R.string.sync_delete_data, R.string.sync_delete_data_summary)
				}
			}
		}

		section(R.string.extensions, ExtensionsSettingsFragment::class.java) {
			group(R.string.auto_update) {
				item(AppSettings.KEY_SHIZUKU_INSTALLER, R.string.shizuku_title, R.string.shizuku_summary)
				if (BuildConfig.FLAVOR == "fdroid") {
					item(AppSettings.KEY_AUTO_UPDATE_EXTENSIONS, R.string.ext_auto_update_title, R.string.ext_auto_update_summary)
				}
				item(AppSettings.KEY_EXTENSION_UPDATE_NOTIFICATIONS, R.string.ext_update_notifications_title, R.string.ext_update_notifications_summary)
			}
			group("Catalog") {
				item("sources_catalog", R.string.manage_extensions, R.string.manage_extensions_summary)
				item("extension_stores", R.string.extension_stores, R.string.manage_stores_summary)
				item("migrate_broken_sources", R.string.migrate_extensions, R.string.migrate_extensions_summary)
				item(AppSettings.KEY_PRIVATE_INSTALLER, R.string.private_extensions, R.string.private_extensions_summary)
			}
			group(R.string.appearance) {
				item(AppSettings.KEY_SOURCES_ORDER, R.string.sort_order)
				item(AppSettings.KEY_SOURCES_LAYOUT, R.string.extension_layout, words = listOf(R.string.chips, R.string.grid, R.string.list))
				item(AppSettings.KEY_SOURCES_GRID_COLUMNS, R.string.extensions_per_row)
			}
			group(R.string.filter) {
				item(AppSettings.KEY_DEFAULT_BROWSE_SORT, R.string.extensions_default_sort, R.string.extensions_default_sort_summary)
				item(AppSettings.KEY_CONTENT_FILTER, R.string.show_extensions, words = listOf(R.string.nsfw_filter, R.string.disable_nsfw, R.string.sfw, R.string.content_warning_mixed, R.string.nsfw))
				item(AppSettings.KEY_INCOGNITO_NSFW, R.string.incognito_for_nsfw, array = R.array.incognito_nsfw_options)
			}
		}

		section(R.string.reader_settings, ReaderSettingsFragment::class.java) {
			group("Mode") {
				item(AppSettings.KEY_READER_MODE, R.string.default_mode, array = R.array.reader_modes)
				item(AppSettings.KEY_READER_MODE_DETECT, R.string.detect_reader_mode, R.string.detect_reader_mode_summary)
				item(AppSettings.KEY_TITLE_TAP_TO_READ, R.string.title_tap_to_read, R.string.title_tap_to_read_summary)
				item(AppSettings.KEY_CHECK_DUPLICATES, R.string.duplicates_check, R.string.duplicates_check_summary)
				item("manage_categories_nav", R.string.manage_categories, words = listOf(R.string.categories, R.string.favourites))
			}
			group("Zoom") {
				item(AppSettings.KEY_ZOOM_MODE, R.string.scale_mode, array = R.array.zoom_modes)
				item(AppSettings.KEY_READER_DOUBLE_TAP_FILL, R.string.double_tap_zoom, R.string.double_tap_zoom_summary)
				item(AppSettings.KEY_READER_ZOOM_BUTTONS, R.string.reader_zoom_buttons, R.string.reader_zoom_buttons_summary)
				item(AppSettings.KEY_WEBTOON_ZOOM, R.string.webtoon_zoom, R.string.webtoon_zoom_summary)
				item(AppSettings.KEY_WEBTOON_ZOOM_OUT, R.string.default_webtoon_zoom_out)
				item(AppSettings.KEY_WEBTOON_GAPS, R.string.webtoon_gaps, R.string.webtoon_gaps_summary)
				item(AppSettings.KEY_SPEECH_BUBBLE_ZOOM, R.string.speech_bubble_zoom, R.string.bubble_zoom_summary, words = listOf(R.string.long_tap_action))
				item(AppSettings.KEY_SPEECH_BUBBLE_SIZE, R.string.speech_bubble_size, words = listOf(R.string.speech_bubble_zoom, R.string.guided_reading), array = R.array.speech_bubble_sizes)
			}
			group("Two pages") {
				item(AppSettings.KEY_READER_DOUBLE_PAGES, R.string.use_two_pages_landscape)
				item(AppSettings.KEY_READER_DOUBLE_FOLDABLE, R.string.auto_double_foldable)
				item(AppSettings.KEY_READER_DOUBLE_PAGES_SENSITIVITY, R.string.two_page_scroll_sensitivity)
			}
			group("Controls") {
				item(AppSettings.KEY_READER_CONTROLS, R.string.reader_controls_in_bottom_bar, R.string.reader_controls_in_bottom_bar_summary, array = R.array.reader_controls)
				item("reader_tap_actions", R.string.reader_actions, R.string.reader_actions_summary)
				item(AppSettings.KEY_READER_CONTROL_LTR, R.string.reader_control_ltr, R.string.reader_control_ltr_summary)
				item(AppSettings.KEY_READER_VOLUME_BUTTONS, R.string.switch_pages_volume_buttons, R.string.switch_pages_volume_buttons_summary)
				item(AppSettings.KEY_READER_NAVIGATION_INVERTED, R.string.reader_navigation_inverted, R.string.reader_navigation_inverted_summary)
				item(AppSettings.KEY_READER_SWIPE_FRICTION, R.string.swipe_friction, array = R.array.swipe_friction)
				item(AppSettings.KEY_READER_ANIMATION, R.string.pages_animation, array = R.array.reader_animation)
				item(AppSettings.KEY_WEBTOON_PULL_GESTURE, R.string.enable_pull_gesture_title, R.string.enable_pull_gesture_summary)
			}
			group("Image") {
				item(AppSettings.KEY_32BIT_COLOR, R.string.enhanced_colors, R.string.enhanced_colors_summary)
				item(AppSettings.KEY_READER_OPTIMIZE, R.string.reader_optimize, R.string.reader_optimize_summary)
				item(AppSettings.KEY_READER_UPSCALE, R.string.reader_upscale, R.string.reader_upscale_summary)
				item(AppSettings.KEY_READER_CROP, R.string.crop_pages, array = R.array.reader_crop)
				item(AppSettings.KEY_READER_ROTATE_WIDE, R.string.rotate_wide_pages, R.string.rotate_wide_pages_summary)
				item(AppSettings.KEY_READER_WIDE_SPLIT, R.string.wide_pages_method, R.string.wide_pages_split)
				item(AppSettings.KEY_READER_WIDE_SPLIT_MANUAL, R.string.wide_pages_split_mode, R.string.wide_pages_split_manual)
				item(AppSettings.KEY_READER_ROTATE_WIDE_INVERT, R.string.rotate_wide_pages_direction, R.string.rotation_counter_clockwise)
			}
			group("Display") {
				item(AppSettings.KEY_READER_FULLSCREEN, R.string.fullscreen_mode, R.string.reader_fullscreen_summary)
				item(AppSettings.KEY_READER_ORIENTATION, R.string.screen_orientation, array = R.array.screen_orientations)
				item(AppSettings.KEY_READER_SCREEN_ON, R.string.keep_screen_on, R.string.keep_screen_on_summary)
				item(AppSettings.KEY_READER_MULTITASK, R.string.reader_multitask, R.string.reader_multitask_summary)
				item(AppSettings.KEY_CHAPTER_JUMP_DIALOG, R.string.chapter_jump_setting_title, R.string.chapter_jump_setting_summary)
			}
			group("Reading info") {
				item(AppSettings.KEY_READER_BAR, R.string.reader_info_bar, R.string.reader_info_bar_summary)
				item(AppSettings.KEY_READER_CHAPTER_BLANK_PAGE, R.string.chapter_blank_page_title, R.string.chapter_blank_page_summary, text = listOf("transition", "separator", "divider", "blank", "chapter"))
			}
			group("Background") {
				item(AppSettings.KEY_READER_BACKGROUND, R.string.background, array = R.array.reader_backgrounds)
				item(AppSettings.KEY_PAGES_NUMBERS, R.string.show_pages_numbers, R.string.show_pages_numbers_summary)
			}
		}

		section(R.string.storage_and_network, StorageAndNetworkSettingsFragment::class.java) {
			group(R.string.storage_usage) {
				item("data_removal", R.string.data_removal, page = DataCleanupSettingsFragment::class.java)
				group(R.string.data_removal, DataCleanupSettingsFragment::class.java) {
					item(AppSettings.KEY_SEARCH_HISTORY_CLEAR, R.string.clear_search_history)
					item(AppSettings.KEY_UPDATES_FEED_CLEAR, R.string.clear_updates_feed)
					item(AppSettings.KEY_THUMBS_CACHE_CLEAR, R.string.clear_thumbs_cache)
					item(AppSettings.KEY_PAGES_CACHE_CLEAR, R.string.clear_pages_cache)
					item(AppSettings.KEY_HTTP_CACHE_CLEAR, R.string.clear_network_cache)
					item(AppSettings.KEY_CLEAR_MANGA_DATA, R.string.clear_database, R.string.clear_database_summary)
					item(AppSettings.KEY_COOKIES_CLEAR, R.string.clear_cookies, R.string.clear_cookies_summary)
					item(AppSettings.KEY_WEBVIEW_CLEAR, R.string.clear_browser_data, R.string.clear_browser_data_summary)
					item(AppSettings.KEY_CHAPTERS_CLEAR, R.string.delete_read_chapters, R.string.delete_read_chapters_summary)
					item(AppSettings.KEY_CHAPTERS_CLEAR_AUTO, R.string.delete_read_chapters_auto, R.string.delete_read_chapters_auto_summary)
					item(AppSettings.KEY_CHAPTERS_CLEAR_KEEP, R.string.delete_read_chapters_keep, R.string.delete_read_chapters_keep_immediate)
				}
			}
			group("Network") {
				item(AppSettings.KEY_PREFETCH_CONTENT, R.string.prefetch_content, array = R.array.network_policy)
				item("proxy", R.string.proxy, page = ProxySettingsFragment::class.java)
				group(R.string.proxy, ProxySettingsFragment::class.java) {
					item(AppSettings.KEY_PROXY_TYPE, R.string.type, array = R.array.proxy_types)
					item(AppSettings.KEY_PROXY_ADDRESS, R.string.address)
					item(AppSettings.KEY_PROXY_PORT, R.string.port)
					item(AppSettings.KEY_PROXY_LOGIN, R.string.username)
					item(AppSettings.KEY_PROXY_PASSWORD, R.string.password)
					item("proxy_test_connection", R.string.test_connection)
				}
				item(AppSettings.KEY_DOH, R.string.dns_over_https, array = R.array.doh_providers)
				item(AppSettings.KEY_MIHON_USER_AGENT, R.string.user_agent, text = listOf("webview", "browser", "mihon"))
				item(AppSettings.KEY_IMAGES_PROXY, R.string.images_proxy_title, array = R.array.image_proxies)
				item(AppSettings.KEY_SSL_BYPASS, R.string.ignore_ssl_errors, R.string.ignore_ssl_errors_summary)
				item(AppSettings.KEY_OFFLINE_DISABLED, R.string.disable_connectivity_check, R.string.disable_connectivity_check_summary)
				item(AppSettings.KEY_ADBLOCK, R.string.adblock, R.string.adblock_summary)
			}
		}

		section(R.string.downloads, DownloadsSettingsFragment::class.java) {
			group("General") {
				item(AppSettings.KEY_LOCAL_MANGA_DIRS, R.string.local_manga_directories)
				item(AppSettings.KEY_LOCAL_STORAGE, R.string.manga_save_location)
				item(AppSettings.KEY_DOWNLOADS_FORMAT, R.string.preferred_download_format, array = R.array.download_formats)
				item(AppSettings.KEY_DOWNLOADS_METERED_NETWORK, R.string.download_over_cellular, array = R.array.metered_network_options)
				item("rebuild_downloads_index", R.string.rebuild_downloads_index, R.string.rebuild_downloads_index_summary)
				item("ignore_dose", R.string.disable_battery_optimization, R.string.disable_battery_optimization_summary_downloads)
			}
			group(R.string.pages_saving) {
				item(AppSettings.KEY_PAGES_SAVE_DIR, R.string.default_page_save_dir)
				item(AppSettings.KEY_PAGES_SAVE_ASK, R.string.ask_for_dest_dir_every_time)
			}
		}

		section(R.string.backup_restore, BackupSettingsFragment::class.java) {
			group(R.string.backup_restore) {
				item("create_backup", R.string.create_backup, R.string.create_backup_summary)
				item("restore_local_backup", R.string.restore_backup, R.string.restore_summary)
				item("backup_periodic_screen", R.string.periodic_backups, R.string.periodic_backups_summary)
				group(R.string.periodic_backups, PeriodicalBackupSettingsFragment::class.java) {
					item(AppSettings.KEY_BACKUP_PERIODICAL_ENABLED, R.string.periodic_backups_enable)
					item(AppSettings.KEY_BACKUP_PERIODICAL_OUTPUT, R.string.backups_output_directory)
					item(AppSettings.KEY_BACKUP_PERIODICAL_FREQ, R.string.backup_frequency)
					item(AppSettings.KEY_BACKUP_PERIODICAL_TRIM, R.string.delete_old_backups, R.string.delete_old_backups_summary)
					item(AppSettings.KEY_BACKUP_PERIODICAL_COUNT, R.string.max_backups_count)
				}
			}
			group(R.string.other_apps) {
				item("restore_backup", R.string.restore_from_tachiyomi, R.string.restore_tachiyomi_summary)
				item("migrate_from_kotatsu", R.string.migrate_from_kotatsu, text = listOf("kotatsu"))
				item("export_to_mihon", R.string.export_to_mihon, R.string.export_to_mihon_summary, text = listOf("mihon", "tachiyomi", "tachibk", "export"))
			}
		}

		section(R.string.check_for_new_chapters, TrackerSettingsFragment::class.java) {
			group("Tracker") {
				item(AppSettings.KEY_TRACKER_ENABLED, R.string.check_new_chapters_title)
				item(AppSettings.KEY_TRACKER_WIFI_ONLY, R.string.only_using_wifi, R.string.tracker_wifi_only_summary)
				item(AppSettings.KEY_TRACKER_FREQUENCY, R.string.frequency_of_check, array = R.array.tracker_frequency)
				item(AppSettings.KEY_TRACK_SOURCES, R.string.track_sources, array = R.array.track_sources)
				item("track_categories", R.string.favourites_categories)
				item("notifications_settings", R.string.notifications_settings)
				item(AppSettings.KEY_FEED_SWIPE_GESTURES, R.string.feed_swipe_gestures, R.string.feed_swipe_gestures_summary)
				item(AppSettings.KEY_TRACKER_NO_NSFW, R.string.disable_nsfw_notifications, R.string.disable_nsfw_notifications_summary)
				item(AppSettings.KEY_TRACKER_FAILURE_NOTIFICATION, R.string.failed_checks_notification, R.string.failed_checks_notification_summary)
				item(AppSettings.KEY_TRACKER_DOWNLOAD, R.string.download_new_chapters)
				item(AppSettings.KEY_FEED_COUNTER_DOT, R.string.feed_counter_dot, R.string.feed_counter_dot_summary)
				item(AppSettings.KEY_TRACKER_SMART_UPDATE, R.string.smart_update, R.string.smart_update_summary)
			}
			group(R.string.debug) {
				item("tracker_debug", R.string.tracker_debug_info, R.string.tracker_debug_info_summary)
				item("ignore_dose", R.string.disable_battery_optimization, R.string.disable_battery_optimization_summary)
				item("track_warning", R.string.tracker_warning)
			}
		}

		section(R.string.services, ServicesSettingsFragment::class.java) {
			group("General") {
				item("suggestions_screen", R.string.suggestions, page = SuggestionsSettingsFragment::class.java)
				group(R.string.suggestions, SuggestionsSettingsFragment::class.java) {
					item(AppSettings.KEY_SUGGESTIONS, R.string.suggestions_enable)
					item(AppSettings.KEY_SUGGESTIONS_WIFI_ONLY, R.string.only_using_wifi, R.string.suggestions_wifi_only_summary)
					item(AppSettings.KEY_SUGGESTIONS_NOTIFICATIONS, R.string.notifications_enable, R.string.suggestions_notifications_summary)
					item(AppSettings.KEY_SUGGESTIONS_EXCLUDE_TAGS, R.string.suggestions_excluded_genres, R.string.suggestions_excluded_genres_summary)
					item(AppSettings.KEY_SUGGESTIONS_EXCLUDE_NSFW, R.string.exclude_nsfw_from_suggestions, R.string.exclude_nsfw_from_suggestions_summary)
					item(AppSettings.KEY_SUGGESTIONS_EXCLUDE_NOVELS, R.string.exclude_novels_from_suggestions, R.string.exclude_novels_from_suggestions_summary)
				}
				item(AppSettings.KEY_RELATED_MANGA, R.string.related_manga, R.string.related_manga_summary)
				item(AppSettings.KEY_STATS_ENABLED, R.string.reading_stats)
				item(AppSettings.KEY_READING_TIME, R.string.reading_time_estimation, R.string.reading_time_estimation_summary)
				item(AppSettings.KEY_EYE_REMINDER, R.string.eye_reminder)
			}
			group(R.string.tracking) {
				item(AppSettings.KEY_SCROBBLING_PROGRESS_SYNC, R.string.sync_progress_from_tracking, R.string.sync_progress_from_tracking_summary)
				item("bulk_track", R.string.bulk_track, R.string.bulk_track_summary)
				item(AppSettings.KEY_TRACKER_TITLE_LANGUAGE, R.string.tracker_title_language, text = listOf("english", "romaji", "romanized", "native", "korean", "japanese"))
				item("anilist", R.string.anilist)
				item("comick", R.string.comick)
				item("kitsu", R.string.kitsu)
				item("mal", R.string.mal)
				item("mangabaka", R.string.mangabaka)
				item("shikimori", R.string.shikimori)
			}
			group(R.string.discord) {
				item(AppSettings.KEY_DISCORD_RPC, R.string.discord_rpc, R.string.discord_rpc_summary)
				item("discord_connection", R.string.discord_connection)
				item(AppSettings.KEY_DISCORD_RPC_SKIP_NSFW, R.string.disable_nsfw, R.string.rpc_skip_nsfw_summary)
			}
		}

		section(R.string.about, AboutSettingsFragment::class.java) {
			group("Updates") {
				item("app_version", R.string.check_for_updates)
				if (BuildConfig.FLAVOR != "fdroid") {
					item(AppSettings.KEY_APP_AUTO_UPDATE, R.string.app_auto_update, R.string.app_auto_update_summary)
				}
				item("changelog", R.string.changelog, R.string.changelog_summary)
			}
			group("Links") {
				item("about_help", R.string.user_manual, R.string.url_user_manual)
				item("about_github", R.string.source_code, R.string.url_github)
				item("about_discord", R.string.discord, R.string.url_discord_web)
				item("about_licenses", R.string.licenses, R.string.licenses_summary)
			}
			group("Diagnostics") {
				item("developer_testing_tools", R.string.developer_testing_tools)
			}
		}

		return result
	}

	/** A part of the settings: its options are found under [breadcrumbs] and open [page]. */
	private inner class Section(
		private val result: MutableList<SettingsItem>,
		private val breadcrumbs: List<String>,
		private val page: Class<out Fragment>,
	) {

		fun group(title: String, page: Class<out Fragment> = this.page, block: Section.() -> Unit) =
			Section(result, breadcrumbs + title, page).block()

		fun group(@StringRes titleRes: Int, page: Class<out Fragment> = this.page, block: Section.() -> Unit) =
			group(context.getString(titleRes), page, block)

		/** The option is also found by [words], the entries of [array] and [text], none of which are shown. */
		fun item(
			key: String,
			@StringRes titleRes: Int,
			@StringRes summaryRes: Int? = null,
			page: Class<out Fragment> = this.page,
			words: List<Int> = emptyList(),
			@ArrayRes array: Int? = null,
			text: List<String> = emptyList(),
		) {
			val title = context.getString(titleRes)
			val summary = summaryRes?.let(context::getString).orEmpty()
			val keywords = words.map(context::getString) + array?.let(context.resources::getStringArray).orEmpty() + text
			result += SettingsItem(
				key = key,
				title = title,
				breadcrumbs = breadcrumbs,
				searchText = (listOf(title, key, summary) + breadcrumbs + keywords).filter { it.isNotBlank() }.joinToString(" "),
				fragmentClass = page,
			)
		}
	}
}
