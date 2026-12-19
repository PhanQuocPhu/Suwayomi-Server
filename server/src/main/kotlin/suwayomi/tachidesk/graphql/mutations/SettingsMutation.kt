@file:Suppress("RedundantNullableReturnType", "unused")

package suwayomi.tachidesk.graphql.mutations

import com.expediagroup.graphql.generator.annotations.GraphQLIgnore
import suwayomi.tachidesk.graphql.directives.RequireAuth
import suwayomi.tachidesk.graphql.types.DatabaseType
import suwayomi.tachidesk.graphql.types.PartialSettingsType
import suwayomi.tachidesk.graphql.types.Settings
import suwayomi.tachidesk.graphql.types.SettingsType
import suwayomi.tachidesk.server.database.DBManager
import suwayomi.tachidesk.server.serverConfig
import suwayomi.tachidesk.server.settings.SettingsCompat
import suwayomi.tachidesk.server.settings.SettingsUpdater
import suwayomi.tachidesk.server.settings.SettingsValidator
import suwayomi.tachidesk.server.user.ForbiddenException
import suwayomi.tachidesk.server.user.UserPermission
import suwayomi.tachidesk.server.user.hasPermission
import xyz.nulldev.ts.config.GlobalConfigManager

class SettingsMutation {
    data class SetSettingsInput(
        val clientMutationId: String? = null,
        val settings: PartialSettingsType,
    )

    data class SetSettingsPayload(
        val clientMutationId: String?,
        val settings: SettingsType,
    )

    @GraphQLIgnore
    fun updateSettings(settings: Settings) {
        val validationErrors = SettingsValidator.validate(settings, true)
        if (validationErrors.isNotEmpty()) {
            throw Exception("Validation errors: ${validationErrors.joinToString("; ")}")
        }

        SettingsUpdater.updateAll(settings)
    }

    @RequireAuth
    fun setSettings(
        @GraphQLIgnore
        userId: Int,
        @GraphQLIgnore
        permissions: List<UserPermission>,
        input: SetSettingsInput,
    ): SetSettingsPayload {
        val (clientMutationId, settings) = input

        SettingsCompat.applyMovedSettingsToUser(userId, settings)

        if (!permissions.hasPermission(UserPermission.MANAGE_SETTINGS)) {
            return SetSettingsPayload(clientMutationId, SettingsType.masked(userId))
        }

        updateSettings(settings)

        return SetSettingsPayload(clientMutationId, SettingsType(userId))
    }

    data class ResetSettingsInput(
        val clientMutationId: String? = null,
    )

    data class ResetSettingsPayload(
        val clientMutationId: String?,
        val settings: SettingsType,
    )

    @RequireAuth
    fun resetSettings(
        @GraphQLIgnore
        userId: Int,
        @GraphQLIgnore
        permissions: List<UserPermission>,
        input: ResetSettingsInput,
    ): ResetSettingsPayload {
        val (clientMutationId) = input

        SettingsCompat.resetMovedUserSettings(userId)

        if (!permissions.hasPermission(UserPermission.MANAGE_SETTINGS)) {
            return ResetSettingsPayload(clientMutationId, SettingsType.masked(userId))
        }

        GlobalConfigManager.resetUserConfig()
        val settings = SettingsType.defaults()
        updateSettings(settings)

        return ResetSettingsPayload(clientMutationId, settings)
    }

    data class SwitchDatabaseInput(
        val clientMutationId: String? = null,
        val url: String,
        val username: String,
        val password: String,
        val schema: String,
    )

    data class SwitchDatabasePayload(
        val clientMutationId: String?,
        val settings: SettingsType,
    )

    /**
     * Points the server at another PostgreSQL database. The connection is checked first: on failure nothing changes.
     * The server reconnects and migrates the target (creating the schema if missing) once the settings are saved.
     */
    @RequireAuth
    fun switchDatabase(
        @GraphQLIgnore
        userId: Int,
        @GraphQLIgnore
        permissions: List<UserPermission>,
        input: SwitchDatabaseInput,
    ): SwitchDatabasePayload {
        if (!permissions.hasPermission(UserPermission.MANAGE_SETTINGS)) throw ForbiddenException()
        require(input.schema.isNotBlank()) { "Schema must not be empty" }

        try {
            DBManager.checkPostgresConnection(input.url, input.username, input.password)
        } catch (e: Exception) {
            throw Exception("Could not connect to the database: ${e.message}", e)
        }

        serverConfig.databaseUrl.value = input.url
        serverConfig.databaseUsername.value = input.username
        serverConfig.databasePassword.value = input.password
        serverConfig.databaseSchema.value = input.schema
        serverConfig.databaseType.value = DatabaseType.POSTGRESQL

        return SwitchDatabasePayload(input.clientMutationId, SettingsType(userId))
    }
}
