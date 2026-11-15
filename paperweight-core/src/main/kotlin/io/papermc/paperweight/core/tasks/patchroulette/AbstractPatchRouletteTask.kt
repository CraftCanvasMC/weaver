/*
 * paperweight is a Gradle plugin for the PaperMC project.
 *
 * Copyright (c) 2023 Kyle Wood (DenWav)
 *                    Contributors
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation;
 * version 2.1 only, no later versions.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301
 * USA
 */

package io.papermc.paperweight.core.tasks.patchroulette

import io.papermc.paperweight.PaperweightException
import io.papermc.paperweight.core.util.Base64AuthClient
import io.papermc.paperweight.core.util.CloudflareAccessManagedOAuthClient
import io.papermc.paperweight.tasks.*
import io.papermc.paperweight.util.constants.*
import io.papermc.paperweight.util.path
import java.net.URI
import java.net.http.HttpClient
import java.time.Duration
import javax.inject.Inject
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.ProviderFactory
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask

@UntrackedTask(because = "Patch Roulette tasks operate on remote resources and should always run when requested.")
abstract class AbstractPatchRouletteTask : BaseTask() {
    @get:Inject
    abstract val providers: ProviderFactory

    @get:Input
    abstract val endpoint: Property<String>

    @get:Input
    abstract val minecraftVersion: Property<String>

    @get:Internal
    abstract val oauthCacheDirectory: DirectoryProperty

    @get:Input
    @get:Optional
    abstract val authToken: Property<String>

    @get:Input
    @get:Optional
    abstract val authMode: Property<String>

    override fun init() {
        super.init()
        endpoint.convention("https://patch-roulette.papermc.io/api")
        oauthCacheDirectory.set(
            project.gradle.gradleUserHomeDir.resolve("$CACHE_PATH/$PATCH_ROULETTE_OAUTH_CACHE_DIR")
        )
        authToken.convention(providers.gradleProperty("paperweight.patch-roulette-token"))
        authMode.convention(providers.gradleProperty("paperweight.patch-roulette-auth"))
    }

    abstract fun run(api: PatchRouletteApi)

    @TaskAction
    fun runInternal() {
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(30))
            .build()
            .use { client ->
                val token = authToken.orNull?.takeIf { it.isNotBlank() }
                val provider = when (authMode.orNull?.lowercase() ?: "oauth") {
                    "oauth" -> {
                        val oauthClient = CloudflareAccessManagedOAuthClient(
                            client,
                            URI.create(endpoint.get()),
                            oauthCacheDirectory.path,
                        )
                        object : PatchRouletteApi.AuthorizationProvider {
                            override fun authorization(): String = "Bearer " + oauthClient.accessToken().value

                            override fun authorizationForRetry(rejected: String): String = "Bearer " + oauthClient.tokenForRetry(
                                CloudflareAccessManagedOAuthClient.AccessToken(rejected.removePrefix("Bearer "))
                            ).value
                        }
                    }
                    "token" -> {
                        val basic = Base64AuthClient(token ?: throw PaperweightException("paperweight.patch-roulette-token is not set"))
                        object : PatchRouletteApi.AuthorizationProvider {
                            override fun authorization(): String = basic.authorization()

                            override fun authorizationForRetry(rejected: String): String? = null
                        }
                    }
                    else -> throw PaperweightException("paperweight.patch-roulette-auth must be 'oauth' or 'token'")
                }
                run(PatchRouletteApi(client, endpoint.get(), minecraftVersion.get(), provider))
            }
    }
}
