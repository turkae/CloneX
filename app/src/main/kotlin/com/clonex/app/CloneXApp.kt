package com.clonex.app

import android.app.Application
import android.content.Context
import com.clonex.engine.VirtualCore
import com.clonex.engine.compat.HiddenApi

class CloneXApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // En erken asama: once gizli API kisitlamasini kaldir, sonra motoru (ve :vN surecinde kancalari) baslat.
        HiddenApi.init()
        VirtualCore.init(base)
    }
}
