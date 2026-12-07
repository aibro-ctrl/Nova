package ai.nova.wear

import ai.nova.core.health.WearChat
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/** Ответ телефона на вопрос с часов. */
class ChatAnswerService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearChat.ANSWER) return
        val answer = WearChat.decodeAnswer(event.data) ?: return
        WatchChat.onAnswer(answer.id, answer.text)
    }
}
