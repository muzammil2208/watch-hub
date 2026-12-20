package com.watchhub.app.ble

/**
 * Commands of the CMF Watch Pro 2 Bluetooth protocol, as (cmd1, cmd2) pairs.
 *
 * Protocol facts as documented by the Gadgetbridge project's reverse-engineering of this watch
 * (https://gadgetbridge.org). Watch Hub implements its own client from these facts.
 */
enum class CmfCommand(val cmd1: Int, val cmd2: Int) {
    ACTIVITY_DATA(0x0056, 0x0001),
    ACTIVITY_FETCH_1(0xffff, 0x8005),
    ACTIVITY_FETCH_2(0xffff, 0x9057),
    ACTIVITY_FETCH_ACK_1(0xffff, 0x0005),
    ACTIVITY_FETCH_ACK_2(0xffff, 0xa057),
    AUTH_NONCE_REPLY(0xffff, 0x004c),
    AUTH_NONCE_REQUEST(0xffff, 0x804b),
    AUTH_PAIR_REPLY(0xffff, 0x0048),
    AUTH_PAIR_REQUEST(0xffff, 0x8047),
    AUTH_PHONE_NAME(0xffff, 0x8049),
    AUTH_WATCH_MAC(0xffff, 0x0049),
    AUTH_FAILED(0xffff, 0xa061),
    AUTHENTICATED_CONFIRM_REPLY(0xffff, 0x0004),
    AUTHENTICATED_CONFIRM_REQUEST(0xffff, 0x804d),
    BATTERY(0x005c, 0x0001),
    FIRMWARE_VERSION_GET(0xffff, 0x8006),
    FIRMWARE_VERSION_RET(0xffff, 0x0006),
    HEART_RATE_RESTING(0x00da, 0x0001),
    HEART_RATE_MANUAL_AUTO(0x0053, 0x0001),
    HEART_RATE_WORKOUT(0x00e0, 0x0001),
    SLEEP_DATA(0x0058, 0x0001),
    SPO2(0x0055, 0x0001),
    STRESS(0x009d, 0x0001),
    APP_NOTIFICATION(0x0065, 0x0001),
    FIND_PHONE(0x005b, 0x0001),
    FIND_WATCH(0x005d, 0x0001),
    HEART_MONITORING_ALERTS(0xffff, 0x9059),
    HEART_MONITORING_ENABLED_SET(0x009b, 0x0001),
    WAKE_ON_WRIST_RAISE(0x0062, 0x0001),
    STANDING_REMINDER_SET(0x0060, 0x0001),
    WATER_REMINDER_SET(0x0061, 0x0001),
    GOALS_SET(0x005e, 0x0001),
    UNIT_LENGTH(0xffff, 0x9067),
    UNIT_TEMPERATURE(0xffff, 0x9068),
    CALL_REMINDER_REQUEST(0xffff, 0x9066),
    CALL_REMINDER_RESPONSE(0xffff, 0xa066),
    MUSIC_INFO_SET(0xffff, 0x905c),
    MUSIC_INFO_ACK(0xffff, 0xa05c),
    MUSIC_BUTTON(0xffff, 0xa05d),
    ALARMS_SET(0x0063, 0x0001),
    ALARMS_GET(0x0063, 0x0002),
    CONTACTS_SET(0x00d5, 0x0001),
    CONTACTS_GET(0x00d5, 0x0002),
    DO_NOT_DISTURB(0x0099, 0x0001),
    SPORTS_SET(0x00dc, 0x0001),
    WATCHFACE(0x009f, 0x0001),
    // Found by probing a Watch Pro 2: read and set the list of installed faces.
    WATCHFACE_LIST_GET(0x009f, 0x0002),
    WATCHFACE_LIST_SET(0xffff, 0x9055),
    WATCHFACE_LIST_REPLY(0xffff, 0xa055),
    // Learned from Nothing X's own traffic (Watch Pro 2, firmware 1.0.0.73).
    WATCHFACE_INSTALL_INFO(0xffff, 0x9075),
    WATCHFACE_INSTALL_INFO_REPLY(0xffff, 0xa075),
    WIDGETS(0xffff, 0x906d),
    WIDGETS_REPLY(0xffff, 0xa06d),
    QUICK_REPLIES(0xffff, 0x9073),
    QUICK_REPLIES_REPLY(0xffff, 0xa073),
    DO_NOT_DISTURB_GET(0x0099, 0x0002),
    DO_NOT_DISTURB_ACK(0x0099, 0x0003),
    WEATHER_SET_1(0xffff, 0x906b),
    WEATHER_SET_2(0x0066, 0x0001),
    GPS_COORDS(0xffff, 0x906a),
    LANGUAGE_SET(0xffff, 0x9058),
    // Watch face upload (watch-driven: it asks for each chunk).
    WATCHFACE_INIT_1_REQUEST(0xffff, 0x8052),
    WATCHFACE_INIT_1_REPLY(0xffff, 0x0052),
    WATCHFACE_INIT_2_REQUEST(0xffff, 0x9063),
    WATCHFACE_INIT_2_REPLY(0xffff, 0xa063),
    DATA_CHUNK_REQUEST_WATCHFACE(0xffff, 0xa064),
    WATCHFACE_FINISH_ACK_1(0xffff, 0xa065),
    WATCHFACE_FINISH_ACK_2(0xffff, 0x9065),
    TIME(0xffff, 0x8004),
    TIME_FORMAT(0x005f, 0x0001),
    TRIGGER_SYNC(0x005c, 0x0002),
    WORKOUT_GPS(0xffff, 0xa05a),
    WORKOUT_SUMMARY(0x0057, 0x0001),
    WORKOUT_SUMMARY_V3(0x0160, 0x0001),
    // Plaintext data-transfer commands: listed only so incoming frames are not decrypted.
    DATA_CHUNK_WRITE_AGPS(0xffff, 0x905f),
    DATA_CHUNK_WRITE_FIRMWARE(0xffff, 0x9042),
    DATA_CHUNK_WRITE_WATCHFACE(0xffff, 0x9064);

    /** Everything is AES-encrypted except pairing and file-transfer chunks. */
    val encrypted: Boolean
        get() = this !in PLAINTEXT

    /** Health records the watch sends during a sync. */
    val isHealthData: Boolean
        get() = this in HEALTH

    companion object {
        private val PLAINTEXT = setOf(
            AUTH_PAIR_REQUEST, AUTH_PAIR_REPLY,
            DATA_CHUNK_WRITE_AGPS, DATA_CHUNK_WRITE_FIRMWARE, DATA_CHUNK_WRITE_WATCHFACE,
        )
        private val HEALTH = setOf(
            ACTIVITY_DATA, HEART_RATE_RESTING, HEART_RATE_MANUAL_AUTO, HEART_RATE_WORKOUT,
            SLEEP_DATA, SPO2, STRESS, WORKOUT_GPS, WORKOUT_SUMMARY, WORKOUT_SUMMARY_V3, BATTERY,
        )

        fun from(cmd1: Int, cmd2: Int): CmfCommand? = entries.firstOrNull { it.cmd1 == cmd1 && it.cmd2 == cmd2 }
    }
}
