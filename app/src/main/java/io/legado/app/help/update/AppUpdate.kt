package io.legado.app.help.update

import android.os.Parcelable
import androidx.compose.runtime.Immutable
import io.legado.app.help.coroutine.Coroutine
import kotlinx.coroutines.CoroutineScope
import kotlinx.parcelize.Parcelize

object AppUpdate {

    val gitHubUpdate: AppUpdateGitHub by lazy {
        AppUpdateGitHub
    }
    val giteeUpdate: AppUpdateInterface by lazy {
        AppUpdateGitee
    }

    @Immutable
    @Parcelize
    data class UpdateInfo(
        val tagName: String,
        val updateLog: String,
        val downloadUrl: String,
        val fileName: String,
        val appVariant: AppVariant = AppVariant.UNKNOWN,
        val abi: String? = null,
        val isDebug: Boolean = false,
        val size: Long = 0L,
        val digest: String? = null,
    ) : Parcelable

    interface AppUpdateInterface {

        fun check(scope: CoroutineScope): Coroutine<UpdateInfo>

        fun getAllVariants(scope: CoroutineScope): Coroutine<List<UpdateInfo>>

    }

}
