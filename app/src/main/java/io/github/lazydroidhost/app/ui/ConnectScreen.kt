package io.github.lazydroidhost.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.service.isUp
import io.github.lazydroidhost.app.site.HostedSite
import io.github.lazydroidhost.design.Header
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.Page
import io.github.lazydroidhost.design.Panel
import io.github.lazydroidhost.design.Pose
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.SymbolTile
import io.github.lazydroidhost.design.palette
import io.github.lazydroidhost.design.wholeWidth

/** How to get to this phone from outside. */
@Composable
internal fun ConnectScreen(app: HostApp, sites: List<HostedSite>, settings: HostSettings) {
    val state by HostService.state.collectAsStateWithLifecycle()
    val domain by app.domainTunnel.state.collectAsStateWithLifecycle()
    val servers = (state as? HostState.Running)?.servers.orEmpty()
    // Not a filter: each website is asked every time, so that the number of remembered values stays the same.
    val public = settings.sites.map { one ->
        val temporary = sites.firstOrNull { it.id == one.id }?.tunnel?.state?.collectAsStateWithLifecycle()?.value
        servers[one.id] is ServerState.Running && publicAddresses(one.port, domain, temporary).isNotEmpty()
    }.count { it }
    val reach = when {
        servers.values.none { it is ServerState.Running } -> "Nobody can reach your websites right now"
        public == settings.sites.size -> if (public == 1) "Everyone can reach your website" else "Everyone can reach your websites"
        public > 0 -> "Everyone can reach $public of ${settings.sites.size} websites"
        settings.sites.any { it.localNetwork } -> "Only your local network can reach them"
        else -> "Only this phone can reach them"
    }
    Page({ Header("Connect", reach, Pose.CONNECT, state !is HostState.Running) }, columns = true) {
        Reach(state is HostState.Running, public > 0)
        DomainCard(app.domainTunnel, domain, state.isUp, settings, app.settings::update)
        AdminCard(app, settings, state, domain, app.settings::update)
        CertificatesCard(app, settings)
    }
}

/** The way from this phone to everyone, in color as far as it's open. The header says the same in words. */
@Composable
private fun Reach(awake: Boolean, public: Boolean) = Box(Modifier.wholeWidth().clearAndSetSemantics { }) {
    Panel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Stop(Symbol.PHONE, "This phone", awake)
            Way(public, Modifier.weight(1f))
            Stop(Symbol.CLOUD, "Cloudflare", public)
            Way(public, Modifier.weight(1f))
            Stop(Symbol.PEOPLE, "Everyone", public)
        }
    }
}

@Composable
private fun Stop(symbol: Symbol, name: String, on: Boolean) = Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    SymbolTile(symbol, if (on) MaterialTheme.colorScheme.primary else palette.asleep)
    Muted(name)
}

@Composable
private fun Way(on: Boolean, modifier: Modifier) =
    Box(modifier.padding(horizontal = 6.dp).padding(bottom = 26.dp).height(4.dp).clip(CircleShape).background(if (on) palette.good else palette.track))
