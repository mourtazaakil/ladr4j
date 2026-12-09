/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.command;

import picocli.CommandLine.IVersionProvider;

/** Provides the text of {@code --version}: the tool name and the version recorded in the manifest of its jar. */
public final class VersionProvider implements IVersionProvider {

    VersionProvider() {}

    private static final String NAME = "ladr4j";
    private static final String UNKNOWN_VERSION = "unknown";

    @Override
    public String[] getVersion() {
        String version = VersionProvider.class.getPackage().getImplementationVersion();
        return new String[] {NAME + " " + (version == null ? UNKNOWN_VERSION : version)};
    }
}
