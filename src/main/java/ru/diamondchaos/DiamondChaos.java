package ru.diamondchaos;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;

@Mod("diamondchaos")
public class DiamondChaos {
    public DiamondChaos() {
        MinecraftForge.EVENT_BUS.register(Chaos.class);
    }
}
