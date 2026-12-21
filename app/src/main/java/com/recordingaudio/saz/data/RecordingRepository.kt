package com.recordingaudio.saz.data

import com.recordingaudio.saz.model.RecordingEntity
import kotlinx.coroutines.flow.Flow

class RecordingRepository(private val dao: RecordingDao) {
    val recordings: Flow<List<RecordingEntity>> = dao.observeAll()

    suspend fun getById(id: Long): RecordingEntity? = dao.getById(id)

    suspend fun insertUnique(entity: RecordingEntity): Long {
        val existing = dao.getByUri(entity.uriString)
        return if (existing != null) {
            dao.update(entity.copy(id = existing.id))
            existing.id
        } else {
            dao.insert(entity)
        }
    }

    suspend fun rename(entity: RecordingEntity, newFileName: String, newUriString: String) {
        dao.update(entity.copy(fileName = newFileName, uriString = newUriString))
    }

    suspend fun deleteById(id: Long) = dao.deleteById(id)
}
