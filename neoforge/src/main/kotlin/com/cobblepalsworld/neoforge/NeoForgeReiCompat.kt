package com.cobblepalsworld.neoforge

import com.cobblepalsworld.compat.ReiCompat
import me.shedaniel.rei.forge.REIPluginClient

// REI on NeoForge only finds plugins by this annotation, which isn't in the common api
@REIPluginClient
class NeoForgeReiCompat : ReiCompat()
