package oolong.client.ui.settings.habit

import androidx.compose.runtime.Composable
import oolong.client.R
import oolong.client.data.settings.SettingKeys
import oolong.client.data.thread.SubPostSort
import oolong.client.data.thread.ThreadSort
import oolong.client.navigation.HabitSettingsKey
import oolong.client.navigation.LocalNavigator
import oolong.client.navigation.Navigator
import oolong.client.navigation.ProvideNavigator
import oolong.client.ui.main.MainTabs
import oolong.client.ui.settings.components.SettingsScreen
import oolong.client.ui.settings.components.settingsPage
import oolong.client.ui.settings.components.stored

/** Browsing: the home page, forums, threads and pictures. */
val HabitSettings = settingsPage(R.string.title_settings_read_habit, HabitSettingsKey) {
    group(R.string.settings_group_home) {
        switch(SettingKeys.ListSingle, R.string.settings_forum_single)
        switch(SettingKeys.HomePageShowHistoryForum, R.string.settings_home_page_show_history_forum)
        choice(SettingKeys.StartTab, R.string.title_start_tab,
            MainTabs.HOME to R.string.title_main,
            MainTabs.NOTIFICATIONS to R.string.title_notifications,
        )
    }
    group(R.string.settings_group_forum) {
        choice(SettingKeys.DefaultSortType, R.string.title_settings_default_sort_type,
            "0" to R.string.title_sort_by_reply,
            "1" to R.string.title_sort_by_send,
        )
        choice(SettingKeys.ForumFabFunction, R.string.settings_forum_fab_function,
            "post" to R.string.title_new_thread,
            "refresh" to R.string.btn_refresh,
            "back_to_top" to R.string.btn_back_to_top,
            "hide" to R.string.btn_hide,
        )
    }
    group(R.string.settings_group_thread) {
        switch(SettingKeys.ShowBothUsernameAndNickname, R.string.title_show_both_username_and_nickname)
        choice(SettingKeys.SubPostSort, R.string.title_sub_post_sort,
            SubPostSort.Hot.value to R.string.sub_post_sort_hot,
            SubPostSort.Earliest.value to R.string.sub_post_sort_earliest,
        )
        choice(SettingKeys.ThreadSort, R.string.title_thread_sort,
            ThreadSort.Hottest.value.toString() to R.string.sort_hottest,
            ThreadSort.OldestFirst.value.toString() to R.string.sort_oldest_first,
            ThreadSort.NewestFirst.value.toString() to R.string.sort_newest_first,
        )
        switch(SettingKeys.MarkReadThreads, R.string.title_mark_read_threads, enabled = { stored(SettingKeys.KeepHistory) })
        switch(SettingKeys.HideIpLocation, R.string.title_hide_ip_location)
    }
    group(R.string.settings_group_collected) {
        switch(SettingKeys.CollectThreadSeeLz, R.string.settings_collect_thread_see_lz)
        switch(SettingKeys.CollectThreadDescSort, R.string.settings_thread_desc_sort)
    }
    group(R.string.settings_group_image) {
        choice(SettingKeys.ImageLoadType, R.string.title_settings_image_load_type,
            "0" to R.string.title_image_load_type_smart_origin,
            "1" to R.string.title_image_load_type_smart_load,
            "2" to R.string.title_image_load_type_all_origin,
            "3" to R.string.title_image_load_type_all_no,
        )
        switch(SettingKeys.ImageDarkenWhenNightMode, R.string.settings_image_darken_when_night_mode)
        switch(SettingKeys.VideoAutoPip, R.string.settings_video_auto_pip)
        switch(SettingKeys.HideMedia, R.string.title_hide_media)
    }
}

@Composable
fun HabitSettingsPage(navigator: Navigator = LocalNavigator.current) {
    ProvideNavigator(navigator) { SettingsScreen(HabitSettings) }
}
