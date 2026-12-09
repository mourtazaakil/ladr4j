/** Values shared by every convention plugin of the ladr4j build. */
internal object Ladr4jBuild {

    /** Java release targeted by every module: the baseline of Apache Lucene 10. */
    const val JAVA_RELEASE = 21

    /** Source file encoding. */
    const val ENCODING = "UTF-8"

    /** Handle of the project author, also the owner of the repository. */
    const val DEVELOPER_ID = "mourtazaakil"

    /** Header that every Java source file starts with. */
    const val LICENSE_HEADER = """/*
 * Copyright 2026 $DEVELOPER_ID
 * SPDX-License-Identifier: Apache-2.0
 */
"""

    /** JVM option that enables SIMD vector similarity in Lucene through the Panama Vector API. */
    const val VECTOR_MODULE_OPTION = "--add-modules=jdk.incubator.vector"
}
