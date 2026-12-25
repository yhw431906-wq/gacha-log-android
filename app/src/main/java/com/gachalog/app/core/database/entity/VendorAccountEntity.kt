package com.gachalog.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.gachalog.app.core.model.AuthMethod
import com.gachalog.app.core.model.CredentialStatus
import com.gachalog.app.core.model.VendorType

/**
 * 厂商通行证账号表（第一层：厂商账号体系）
 * 例如：同一个鹰角通行证同时关联《明日方舟》与《明日方舟：终末地》的角色 UID；
 * 同一个米哈游通行证未来可同时关联《星铁》《原神》《绝区零》。
 * 注意：绝不存储明文密码，敏感 Token/Cookie 仅通过 [credentialKey] 存于 EncryptedSharedPreferences。
 */
@Entity(
    tableName = "vendor_accounts",
    indices = [
        Index(value = ["vendor_type", "external_account_id"], unique = true)
    ]
)
data class VendorAccountEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "vendor_type")
    val vendorType: VendorType,
    @ColumnInfo(name = "external_account_id")
    val externalAccountId: String,
    @ColumnInfo(name = "display_label")
    val displayLabel: String,
    @ColumnInfo(name = "auth_method")
    val authMethod: AuthMethod,
    @ColumnInfo(name = "credential_key")
    val credentialKey: String,
    @ColumnInfo(name = "status")
    val status: CredentialStatus = CredentialStatus.VALID,
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis()
)
