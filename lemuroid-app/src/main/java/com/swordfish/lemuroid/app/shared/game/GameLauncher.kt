package com.swordfish.lemuroid.app.shared.game

import android.app.Activity
import android.net.Uri
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.shared.main.GameLaunchTaskHandler
import com.swordfish.lemuroid.common.displayToast
import com.swordfish.lemuroid.lib.core.CoresSelection
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.db.RetrogradeDatabase
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.storage.ArcadeRomIdentity
import com.swordfish.lemuroid.lib.storage.DirectoriesManager
import java.io.File
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GameLauncher(
    private val coresSelection: CoresSelection,
    private val gameLaunchTaskHandler: GameLaunchTaskHandler,
    private val retrogradeDb: RetrogradeDatabase,
) {
    @OptIn(DelicateCoroutinesApi::class)
    fun launchGameAsync(
        activity: Activity,
        game: Game,
        loadSave: Boolean,
        leanback: Boolean,
        onLaunch: () -> Unit = {},
    ): Boolean {
        if (GameProcessLock.isHeldByAnotherProcess(activity.applicationContext)) {
            activity.displayToast(R.string.game_process_another_game_running)
            return false
        }

        GlobalScope.launch {
            // The UI can return a cached database row before the next library rescan.
            // Normalize it again immediately before choosing the core.
            val launchGame = withContext(Dispatchers.IO) {
                val uri = Uri.parse(game.fileUri)
                val file = uri.path?.takeIf { uri.scheme == "file" }?.let(::File)
                val arcade = file?.let {
                    ArcadeRomIdentity.managedSystem(DirectoriesManager(activity.applicationContext).getDownloadedRomsDirectory(), it)
                }
                if (arcade != null && file != null) game.copy(systemId = arcade.dbname, fileName = file.name) else game
            }
            val system = GameSystem.findById(launchGame.systemId)
            val coreConfig = coresSelection.getCoreConfigForSystem(system)
            gameLaunchTaskHandler.handleGameStart(activity.applicationContext)
            withContext(Dispatchers.Main) {
                BaseGameActivity.launchGame(activity, coreConfig, launchGame, loadSave, leanback)
            }
            delay(1000)
            retrogradeDb.gameDao().updateLastPlayedAt(game.id, System.currentTimeMillis())
            withContext(Dispatchers.Main) { onLaunch() }
        }

        return true
    }
}
