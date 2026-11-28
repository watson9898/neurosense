package br.com.neurosense

import android.app.Application
import br.com.neurosense.ble.RawLog
import br.com.neurosense.data.Store
import br.com.neurosense.live.LiveBus
import br.com.neurosense.live.SensorLog

/**
 * Inicializa o armazenamento antes de qualquer tela, notificação ou mensagem do relógio
 * (o serviço do relógio pode acordar o app com a tela fechada).
 */
class NeuroApp : Application() {
    override fun onCreate() {
        super.onCreate()
        br.com.neurosense.auth.Auth.init(this)
        Store.init(this)
        SensorLog.init(this)
        RawLog.init(this)
        br.com.neurosense.live.AlarmSettings.init(this)
        br.com.neurosense.data.ProfileStore.init(this)
        br.com.neurosense.agent.AgentStore.init(this)
        br.com.neurosense.data.DiaryStore.init(this)
        br.com.neurosense.data.SymptomStore.init(this)
        br.com.neurosense.data.PlaceStore.init(this)
        LiveBus.init(this)
    }
}
