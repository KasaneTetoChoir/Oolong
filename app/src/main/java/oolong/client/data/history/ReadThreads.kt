package oolong.client.data.history

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import oolong.client.arch.ApplicationScope
import oolong.client.arch.IoDispatcher
import oolong.client.data.settings.SettingKeys
import oolong.client.data.settings.Settings
import oolong.client.database.HistoryDao
import javax.inject.Inject
import javax.inject.Singleton

/** The threads the current account has read, by its history, for lists to mark. */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ReadThreads @Inject constructor(
    dao: HistoryDao,
    owner: HistoryOwner,
    settings: Settings,
    @ApplicationScope scope: CoroutineScope,
    @IoDispatcher io: CoroutineDispatcher,
) {
    /**
     * How many replies each thread read had then, by its id, -1 when unknown. Empty while history
     * is turned off or the user doesn't want threads marked.
     */
    val replies: StateFlow<Map<Long, Int>> =
        combine(owner.uid, settings.flow(SettingKeys.MarkReadThreads), settings.flow(SettingKeys.KeepHistory)) { uid, marks, keeps ->
            uid.takeIf { marks && keeps }
        }
            .distinctUntilChanged()
            .flatMapLatest { uid ->
                if (uid == null) flowOf(emptyMap()) else dao.readThreads(uid).map { threads -> threads.associate { it.threadId to it.replies } }
            }
            .distinctUntilChanged()
            .flowOn(io)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())
}
