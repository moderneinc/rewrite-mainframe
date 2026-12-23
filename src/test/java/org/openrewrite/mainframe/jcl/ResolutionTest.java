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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.Parser;
import org.openrewrite.SourceFile;
import org.openrewrite.internal.ObjectMappers;
import org.openrewrite.mainframe.jcl.marker.ExpandedMember;
import org.openrewrite.mainframe.jcl.trait.ExecutionPath;
import org.openrewrite.mainframe.jcl.trait.Gap;
import org.openrewrite.mainframe.jcl.tree.Jcl;
import org.openrewrite.mainframe.jcl.tree.Statement;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/// Which member an `EXEC` or `INCLUDE` resolves to, in a repository laid out the way an Endevor
/// export lays one out: `<system>/<subsystem>/<type>/<element>`, with a job and an INCLUDE group
/// sharing a name in different types, as Endevor allows.
class ResolutionTest {

    private static final String TEMPLATE = """
      //%%%%JOBNAM.%%%%JOBCARAC JOB (0000,0000,A100),'%s'
      //LIBS     JCLLIB ORDER=(%%%%PREF..%%%%PROJ..%%%%LIV.PROC,
      //             SHOP.S2.BATCHA.JCLPROC.SOL)
      //RUN      EXEC PGM=PAYB010
      //         INCLUDE MEMBER=FAM01
      //         INCLUDE MEMBER=FAM02
      """;

    private static final String BLOCK = """
      //RUN.SYSOUT DD SYSOUT=*
      """;

    private static String procedure(String name, String program) {
        return "//" + name + " PROC\n//STEP     EXEC PGM=" + program + "\n//         PEND\n";
    }

    @TempDir
    Path root;

    private final Map<String, String> repository = new LinkedHashMap<>();

    @BeforeEach
    void endevorExport() {
        repository.put("BATCHA/BATCHA/JCL/FAM01.JCL", TEMPLATE.formatted("FAM01"));
        repository.put("BATCHA/BATCHA/JCL/FAM02.JCL", TEMPLATE.formatted("FAM02"));
        repository.put("BATCHA/BATCHA/JCL/NIGHTLY.JCL", """
          //NIGHTLY  JOB (ACCT),'NIGHTLY'
          //LIBS     JCLLIB ORDER=SHOP.S2.BATCHA.JCLPROC.SOL
          //STEP1    EXEC STDRUN
          """);
        repository.put("BATCHA/BATCHA/JCL/RECON.JCL", """
          //RECON    JOB (ACCT),'RECON'
          //STEP1    EXEC PGM=PAYB030
          """);
        repository.put("BATCHA/BATCHA/JCL/DAILY.JCL", """
          //DAILY    JOB (ACCT),'DAILY'
          //STEP1    EXEC RECON
          """);
        repository.put("BATCHA/BATCHA/JCL/ADHOC.JCL", """
          //ADHOC    JOB (ACCT),'ADHOC'
          //STEP1    EXEC STDRUN
          """);
        repository.put("BATCHA/BATCHA/JCLPROC/FAM01.PRC", BLOCK);
        repository.put("BATCHA/BATCHA/JCLPROC/FAM02.PRC", BLOCK);
        repository.put("BATCHA/BATCHA/JCLPROC/STDRUN.PRC", procedure("STDRUN", "PAYB010"));
        repository.put("BATCHA/BATCHA/JCLPROC/RECON.PRC", procedure("RECON", "PAYB031"));
        repository.put("BATCHA/BATCHB/JCLPROC/STDRUN.PRC", procedure("STDRUN", "PAYB110"));
    }

    private Map<Path, Jcl.CompilationUnit> parse() throws IOException {
        List<Path> paths = new ArrayList<>();
        for (Map.Entry<String, String> file : repository.entrySet()) {
            Path path = root.resolve(file.getKey());
            Files.createDirectories(path.getParent());
            Files.writeString(path, file.getValue());
            paths.add(path);
        }
        List<Parser.Input> inputs = new ArrayList<>();
        for (Path path : paths) {
            inputs.add(new Parser.Input(path, () -> {
                try {
                    return Files.newInputStream(path);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }));
        }
        Map<Path, Jcl.CompilationUnit> parsed = new LinkedHashMap<>();
        JclParser.builder().procedureLibrary(paths).build()
          .parseInputs(inputs, root, new InMemoryExecutionContext(Throwable::printStackTrace))
          .forEach(source -> {
              assertThat(source).isInstanceOf(Jcl.CompilationUnit.class);
              parsed.put(source.getSourcePath(), (Jcl.CompilationUnit) source);
          });
        return parsed;
    }

    private ExpandedMember member(String source, String calls) throws IOException {
        Jcl.CompilationUnit cu = parse().get(Path.of(source));
        for (Statement statement : cu.getStatements()) {
            Optional<ExpandedMember> marker = statement.getMarkers().findFirst(ExpandedMember.class);
            if (marker.isPresent() && marker.get().getMemberName().equalsIgnoreCase(calls)) {
                return marker.get();
            }
        }
        throw new AssertionError(source + " does not call " + calls);
    }

    private static List<Jcl.Expansion> expansions(Jcl.CompilationUnit cu) {
        return new JclIsoVisitor<List<Jcl.Expansion>>() {
            @Override
            public Jcl.Expansion visitExpansion(Jcl.Expansion expansion, List<Jcl.Expansion> out) {
                out.add(expansion);
                return super.visitExpansion(expansion, out);
            }
        }.reduce(cu, new ArrayList<>());
    }

    @Test
    void anIncludeFindsTheBlockInTheMappedLibraryNotTheJobOfTheSameName() throws IOException {
        assertThat(member("BATCHA/BATCHA/JCL/FAM01.JCL", "FAM02")).satisfies(fam02 -> {
            assertThat(fam02.getStatus()).isEqualTo(ExpandedMember.Status.EXPANDED);
            assertThat(fam02.getSourcePath()).isEqualTo("BATCHA/BATCHA/JCLPROC/FAM02.PRC");
            assertThat(fam02.getDataSet()).isEqualTo("SHOP.S2.BATCHA.JCLPROC.SOL");
            assertThat(fam02.isAfterUnknownLibraries()).isTrue();
        });
        assertThat(expansions(parse().get(Path.of("BATCHA/BATCHA/JCL/FAM01.JCL")))).hasSize(2);
    }

    @Test
    void aProcedureInTheMappedLibraryWinsOverASameNamedOneElsewhere() throws IOException {
        assertThat(member("BATCHA/BATCHA/JCL/NIGHTLY.JCL", "STDRUN")).satisfies(stdrun -> {
            assertThat(stdrun.getStatus()).isEqualTo(ExpandedMember.Status.EXPANDED);
            assertThat(stdrun.getSourcePath()).isEqualTo("BATCHA/BATCHA/JCLPROC/STDRUN.PRC");
            assertThat(stdrun.isAfterUnknownLibraries()).isFalse();
        });
    }

    @Test
    void withoutAJclLibTheOnlyProcedureOfTheNameIsUsed() throws IOException {
        assertThat(member("BATCHA/BATCHA/JCL/DAILY.JCL", "RECON")).satisfies(recon -> {
            assertThat(recon.getStatus()).isEqualTo(ExpandedMember.Status.EXPANDED);
            assertThat(recon.getSourcePath()).isEqualTo("BATCHA/BATCHA/JCLPROC/RECON.PRC");
            assertThat(recon.getDataSet()).isNull();
        });
    }

    @Test
    void twoProceduresOfTheNameAndNoLibraryToChooseIsAmbiguous() throws IOException {
        assertThat(member("BATCHA/BATCHA/JCL/ADHOC.JCL", "STDRUN")).satisfies(stdrun -> {
            assertThat(stdrun.getStatus()).isEqualTo(ExpandedMember.Status.AMBIGUOUS);
            assertThat(stdrun.getCandidates()).containsExactlyInAnyOrder(
              "BATCHA/BATCHA/JCLPROC/STDRUN.PRC", "BATCHA/BATCHB/JCLPROC/STDRUN.PRC");
        });
        assertThat(expansions(parse().get(Path.of("BATCHA/BATCHA/JCL/ADHOC.JCL")))).isEmpty();
    }

    /// The library is mapped by its name alone: a job that searches only one library and calls a name
    /// that library's folder holds as a job would be evidence against the mapping, since a job that
    /// converts cannot have found a job.
    @Test
    void aJobFoundFirstInTheLibraryIsAConversionError() throws IOException {
        repository.put("BATCHA/BATCHA/JCL/BAD.JCL", """
          //BAD      JOB (ACCT),'BAD'
          //LIBS     JCLLIB ORDER=(SHOP.S2.BATCHA.JCL.SOL,SHOP.S2.BATCHA.JCLPROC.SOL)
          //STEP1    EXEC RECON
          """);
        assertThat(member("BATCHA/BATCHA/JCL/BAD.JCL", "RECON")).satisfies(recon -> {
            assertThat(recon.getStatus()).isEqualTo(ExpandedMember.Status.NOT_A_PROCEDURE);
            assertThat(recon.getSourcePath()).isEqualTo("BATCHA/BATCHA/JCL/RECON.JCL");
        });
    }

    @Test
    void aNameNothingHoldsIsMissing() throws IOException {
        repository.put("BATCHA/BATCHA/JCL/GONE.JCL", """
          //GONE     JOB (ACCT),'GONE'
          //STEP1    EXEC NOSUCH
          """);
        assertThat(member("BATCHA/BATCHA/JCL/GONE.JCL", "NOSUCH").getStatus())
          .isEqualTo(ExpandedMember.Status.MISSING);
    }

    @Test
    void aProcedureParsedOnItsOwnStillResolvesWhatItCalls() throws IOException {
        repository.put("BATCHA/BATCHA/JCLPROC/OUTER.PRC", """
          //OUTER    PROC
          //STEP     EXEC RECON
          //         PEND
          """);
        assertThat(member("BATCHA/BATCHA/JCLPROC/OUTER.PRC", "RECON").getSourcePath())
          .isEqualTo("BATCHA/BATCHA/JCLPROC/RECON.PRC");
    }

    /// An LST is written on one machine and read on another, so the paths it records are the ones
    /// relative to the repository, not wherever it was checked out to be built.
    @Test
    void theMemberUsedIsRecordedRelativeToTheRepositoryInTheLst() throws IOException {
        ExpandedMember recon = member("BATCHA/BATCHA/JCL/DAILY.JCL", "RECON");
        var mapper = ObjectMappers.propertyBasedMapper(null);
        ExpandedMember read = mapper.readValue(mapper.writeValueAsString(recon), ExpandedMember.class);
        assertThat(read.getSourcePath()).isEqualTo("BATCHA/BATCHA/JCLPROC/RECON.PRC");
    }

    @Test
    void anExpandedMemberWrittenBeforeTheseFieldsStillReads() throws IOException {
        ExpandedMember member = ObjectMappers.propertyBasedMapper(null).readValue("""
          {"@c":"org.openrewrite.mainframe.jcl.marker.ExpandedMember","@ref":1,
           "id":"8c3ab2d1-6f0e-4c3a-9b52-1d2e3f405162","status":"EXPANDED","memberName":"CLMBATCH"}
          """, ExpandedMember.class);
        assertThat(member.getStatus()).isEqualTo(ExpandedMember.Status.EXPANDED);
        assertThat(member.getSourcePath()).isNull();
        assertThat(member.getCandidates()).isNull();
    }

    @Test
    void anAmbiguousProcedureIsAGapOfItsOwnAndLeavesTheStepUnread() throws IOException {
        Jcl.CompilationUnit adhoc = parse().get(Path.of("BATCHA/BATCHA/JCL/ADHOC.JCL"));
        assertThat(new ExecutionPath.Matcher().lower(adhoc).findFirst()).hasValueSatisfying(path -> {
            assertThat(path.getStep().isProcedureMissing()).isTrue();
            assertThat(path.getGaps()).extracting(Gap::getKind).containsExactly(Gap.Kind.PROCEDURE_AMBIGUOUS);
        });
        assertThat(ExpandedPrinter.print(adhoc)).contains("//*+ MEMBER STDRUN AMBIGUOUS");
    }

    @Test
    void aJobWhereAProcedureWasExpectedIsAGapOfItsOwn() throws IOException {
        repository.put("BATCHA/BATCHA/JCL/BAD.JCL", """
          //BAD      JOB (ACCT),'BAD'
          //LIBS     JCLLIB ORDER=(SHOP.S2.BATCHA.JCL.SOL,SHOP.S2.BATCHA.JCLPROC.SOL)
          //STEP1    EXEC RECON
          """);
        Jcl.CompilationUnit bad = parse().get(Path.of("BATCHA/BATCHA/JCL/BAD.JCL"));
        assertThat(new ExecutionPath.Matcher().lower(bad).findFirst()).hasValueSatisfying(path ->
          assertThat(path.getGaps()).extracting(Gap::getKind).containsExactly(Gap.Kind.PROCEDURE_IS_A_JOB));
        assertThat(ExpandedPrinter.print(bad)).contains("//*+ MEMBER RECON IS A JOB");
    }

    @Test
    void aProcedureCallingItselfIsStillMissingToReadersOfTheStep() throws IOException {
        repository.put("BATCHA/BATCHA/JCLPROC/LOOPER.PRC", """
          //LOOPER   PROC
          //INNER    EXEC LOOPER
          //         PEND
          """);
        repository.put("BATCHA/BATCHA/JCL/LOOP.JCL", """
          //LOOP     JOB (ACCT),'LOOP'
          //STEP1    EXEC LOOPER
          """);
        Jcl.CompilationUnit loop = parse().get(Path.of("BATCHA/BATCHA/JCL/LOOP.JCL"));
        assertThat(new ExecutionPath.Matcher().lower(loop).findFirst()).hasValueSatisfying(path ->
          assertThat(path.getGaps()).extracting(Gap::getKind).contains(Gap.Kind.PROCEDURE_MISSING));
    }
}
