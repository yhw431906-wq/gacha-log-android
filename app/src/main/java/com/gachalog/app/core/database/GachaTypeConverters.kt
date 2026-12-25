package com.gachalog.app.core.database

import androidx.room.TypeConverter
import com.gachalog.app.core.model.AccountAuthSource
import com.gachalog.app.core.model.AuthMethod
import com.gachalog.app.core.model.CredentialStatus
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.model.SyncSource
import com.gachalog.app.core.model.SyncStatus
import com.gachalog.app.core.model.VendorType

class GachaTypeConverters {
    @TypeConverter
    fun fromVendorType(value: VendorType): String = value.name

    @TypeConverter
    fun toVendorType(value: String): VendorType = VendorType.valueOf(value)

    @TypeConverter
    fun fromGameId(value: GameId): String = value.name

    @TypeConverter
    fun toGameId(value: String): GameId = GameId.valueOf(value)

    @TypeConverter
    fun fromServerChannel(value: ServerChannel): String = value.name

    @TypeConverter
    fun toServerChannel(value: String): ServerChannel = ServerChannel.valueOf(value)

    @TypeConverter
    fun fromAuthMethod(value: AuthMethod): String = value.name

    @TypeConverter
    fun toAuthMethod(value: String): AuthMethod = AuthMethod.valueOf(value)

    @TypeConverter
    fun fromCredentialStatus(value: CredentialStatus): String = value.name

    @TypeConverter
    fun toCredentialStatus(value: String): CredentialStatus = CredentialStatus.valueOf(value)

    @TypeConverter
    fun fromAccountAuthSource(value: AccountAuthSource): String = value.name

    @TypeConverter
    fun toAccountAuthSource(value: String): AccountAuthSource = AccountAuthSource.valueOf(value)

    @TypeConverter
    fun fromSyncSource(value: SyncSource): String = value.name

    @TypeConverter
    fun toSyncSource(value: String): SyncSource = SyncSource.valueOf(value)

    @TypeConverter
    fun fromSyncStatus(value: SyncStatus): String = value.name

    @TypeConverter
    fun toSyncStatus(value: String): SyncStatus = SyncStatus.valueOf(value)
}
