package suwayomi.tachidesk.graphql

import suwayomi.tachidesk.server.serverConfig
import suwayomi.tachidesk.server.user.UserPermission
import suwayomi.tachidesk.server.user.UserType
import suwayomi.tachidesk.test.GraphQLTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SwitchDatabaseMutationTest : GraphQLTest() {
    private fun switchDatabase(
        url: String,
        user: UserType = admin,
    ) = graphql(
        """
        mutation {
            switchDatabase(input: { url: "$url", username: "nobody", password: "nope", schema: "other" }) {
                settings { databaseUrl }
            }
        }
        """.trimIndent(),
        user = user,
    )

    @Test
    fun unreachableDatabaseIsRejectedAndSettingsStayUnchanged() {
        val before = listOf(serverConfig.databaseType.value, serverConfig.databaseUrl.value, serverConfig.databaseSchema.value)

        // port 1 refuses connections, so this fails fast without network access
        val response = switchDatabase("postgresql://127.0.0.1:1/missing")

        response.assertHasError()
        assertTrue(
            response.errors!!.any { it.message.contains("Could not connect to the database") },
            "Expected a connection error but got: ${response.errors}",
        )
        assertEquals(before, listOf(serverConfig.databaseType.value, serverConfig.databaseUrl.value, serverConfig.databaseSchema.value))
    }

    @Test
    fun userWithoutManageSettingsIsForbidden() {
        val userId = createTestUser("dbswitchviewer")
        val response = switchDatabase("postgresql://127.0.0.1:1/missing", UserType.User(userId, listOf(UserPermission.DOWNLOAD_CHAPTERS)))

        assertTrue(
            response.errors?.any { it.message.contains("Forbidden") } == true,
            "Expected a Forbidden error but got: ${response.errors}",
        )
    }
}
