/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli;

import picocli.CommandLine.IVersionProvider;

/** Provides the text of {@code --version}: the tool name and the version recorded in the manifest of its jar. */
final class VersionProvider implements IVersionProvider {

    private static final String NAME = "ladr4j";
    private static final String UNKNOWN_VERSION = "unknown";

    @Override
    public String[] getVersion() {
        String version = Ladr4jCommand.class.getPackage().getImplementationVersion();
        return new String[] {NAME + " " + (version == null ? UNKNOWN_VERSION : version)};
    }
}
