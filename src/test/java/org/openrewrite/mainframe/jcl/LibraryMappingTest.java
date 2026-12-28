/*
 * Copyright 2026 the original author or authors.
 * <p>
 * Licensed under the Moderne Source Available License (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * https://docs.moderne.io/licensing/moderne-source-available-license
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.openrewrite.mainframe.jcl;

import org.junit.jupiter.api.Test;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.mainframe.jcl.tree.Jcl;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/// Which folder of a repository holds each library a job's `JCLLIB` names, worked out from the
/// repository alone.
class LibraryMappingTest {

    private static final String PROCEDURE = """
      //RUN      PROC
      //STEP     EXEC PGM=IEFBR14
      //         PEND
      """;

    private static LibraryMapping derive(String... pathsAndSources) {
        Map<Path, Jcl.CompilationUnit> members = new LinkedHashMap<>();
        for (int i = 0; i < pathsAndSources.length; i += 2) {
            members.put(Path.of(pathsAndSources[i]), (Jcl.CompilationUnit) JclParser.builder().build()
              .parse(new InMemoryExecutionContext(Throwable::printStackTrace), pathsAndSources[i + 1])
              .findFirst().orElseThrow());
        }
        return LibraryMapping.derive(members);
    }

    private static String job(String jcllib, String call) {
        return "//JOB1     JOB (ACCT),'JOB'\n" +
               "//LIBS     JCLLIB ORDER=" + jcllib + "\n" +
               "//STEP1    EXEC " + call + "\n";
    }

    @Test
    void aFolderWhosePathIsQualifiersOfTheLibraryHoldsIt() {
        LibraryMapping mapping = derive(
          "BATCHA/BATCHA/JCLPROC/STDRUN.PRC", PROCEDURE,
          "BATCHA/BATCHB/JCLPROC/STDRUN.PRC", PROCEDURE,
          "BATCHA/BATCHA/JCL/NIGHTLY.JCL", job("SHOP.S2.BATCHA.JCLPROC.SOL", "STDRUN"));
        assertThat(mapping.folderOf("shop.s2.batcha.jclproc.sol")).isEqualTo(Path.of("BATCHA/BATCHA/JCLPROC"));
    }

    @Test
    void theJobsSearchingOnlyOneLibraryShowWhichFolderItIs() {
        LibraryMapping mapping = derive(
          "claims/proc/CLMBATCH.prc", PROCEDURE,
          "claims/jcl/CLMJ010.jcl", job("CLM.PROD.PROCLIB", "CLMBATCH"));
        assertThat(mapping.folderOf("CLM.PROD.PROCLIB")).isEqualTo(Path.of("claims/proc"));
    }

    @Test
    void evidenceAgainstTheNamedFolderMapsNothing() {
        LibraryMapping mapping = derive(
          "SHOP/PROC/OTHER.PRC", PROCEDURE,
          "ELSEWHERE/RUNIT.PRC", PROCEDURE,
          "JCL/JOB1.JCL", job("SHOP.PROC", "RUNIT"));
        assertThat(mapping.folderOf("SHOP.PROC")).isNull();
    }

    @Test
    void twoNamedFoldersMapNothing() {
        LibraryMapping mapping = derive(
          "PROD/PROC/A.PRC", PROCEDURE,
          "PROC/PROD/B.PRC", PROCEDURE,
          "JCL/JOB1.JCL", job("PROD.PROC", "IEFBR14"));
        assertThat(mapping.folderOf("PROD.PROC")).isNull();
    }

    @Test
    void aSymbolicLibraryIsNeverMapped() {
        LibraryMapping mapping = derive(
          "HLQ/PROC/X.PRC", PROCEDURE,
          "JCL/JOB1.JCL", job("&HLQ..PROC", "X"));
        assertThat(mapping.folderOf("&HLQ..PROC")).isNull();
    }

    @Test
    void aJobIsNeverACandidate() {
        LibraryMapping mapping = derive(
          "JCL/FAM01.JCL", "//FAM01    JOB (ACCT),'FAM01'\n//RUN      EXEC PGM=IEFBR14\n",
          "JCLPROC/FAM01.PRC", "//SYSOUT   DD SYSOUT=*\n");
        assertThat(mapping.candidates("fam01")).containsExactly(Path.of("JCLPROC/FAM01.PRC"));
    }
}
