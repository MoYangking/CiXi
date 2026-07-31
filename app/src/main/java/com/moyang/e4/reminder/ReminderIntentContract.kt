package com.moyang.e4.reminder

/** Defines the private protocol shared by the reminder controller, service and receivers. */
internal object ReminderIntentContract {
    const val ACTION_START_REVIEW_SESSION = "com.moyang.e4.action.START_REVIEW_SESSION"
    const val ACTION_RECOVER_REMINDER_SERVICE = "com.moyang.e4.action.RECOVER_REMINDER_SERVICE"
    const val EXTRA_ENABLE_PERSISTENT_RECOVERY = "extra_enable_persistent_recovery"
    const val EXTRA_REVIEW_TYPE = "extra_review_type"
    const val EXTRA_REVIEW_WORD_IDS = "extra_review_word_ids"
    const val EXTRA_REVIEW_ROUND_KEY = "extra_review_round_key"
    const val EXTRA_REVIEW_QUESTION_COUNT = "extra_review_question_count"
}
