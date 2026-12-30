package com.justkidding.web;

import com.justkidding.game.Phase;
import com.justkidding.game.Settings;

/** Every message from a browser. Which fields are set depends on the type. */
record ClientMessage(
    String type, String name, String code, String token, Boolean onlyIfFree,
    Settings settings, String text, Integer option, Integer round, Phase phase) {}
