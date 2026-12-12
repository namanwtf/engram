package io.github.namanwtf.engram.ui.state

import kotlinx.coroutines.CoroutineScope

/** Everything the signed-in screens read and do. Created at unlock, cancelled and dropped at lock. */
class SessionModels(val controller: AppController, val scope: CoroutineScope) {
    val capture = CaptureModel(controller, scope)
    val home = HomeModel(controller, scope)
    val timeline = TimelineModel(controller, scope)
    val search = SearchModel(controller, scope)
    val people = PeopleModel(controller, scope)
    val item = ItemModel(controller, scope)
    val privacy = PrivacyModel(controller, scope)
    val export = ExportModel(controller, scope)
}
