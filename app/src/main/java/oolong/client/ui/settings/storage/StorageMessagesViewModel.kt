package oolong.client.ui.settings.storage

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import oolong.client.data.privatemessage.PrivateMessageRepository
import javax.inject.Inject

/** The private messages kept on the device, as the storage page shows them and clears their pictures. */
@HiltViewModel
class StorageMessagesViewModel @Inject constructor(
    private val repository: PrivateMessageRepository,
) : ViewModel() {
    suspend fun textBytes(): Long = repository.textBytes()

    suspend fun pictureBytes(): Long = repository.pictureBytes()

    suspend fun clearPictures() = repository.clearPictures()

    suspend fun clearMessages() = repository.clearMessages()
}
