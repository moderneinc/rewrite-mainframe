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
package org.openrewrite.mainframe.cobol;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.Parser;
import org.openrewrite.SourceFile;
import org.openrewrite.mainframe.assembler.AssemblerParser;
import org.openrewrite.mainframe.bms.BmsParser;
import org.openrewrite.mainframe.controlcard.idcams.IdcamsParser;
import org.openrewrite.mainframe.controlcard.sort.SortParser;
import org.openrewrite.mainframe.controlcard.utility.UtilityParser;
import org.openrewrite.mainframe.controlm.ControlMParser;
import org.openrewrite.mainframe.db2.Db2Parser;
import org.openrewrite.mainframe.db2.bind.BindParser;
import org.openrewrite.mainframe.ims.ImsParser;
import org.openrewrite.mainframe.jcl.JclParser;
import org.openrewrite.mainframe.linkedit.LinkEditParser;
import org.openrewrite.tree.ParseError;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

import static java.util.Collections.singletonList;
import static java.util.stream.Collectors.toList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

/**
 * Every member of each fixture, against every reader this repository has.
 * <p>
 * A fixture is written so that all of it reads, so a member a reader takes must parse and print
 * back byte for byte. The other half matters as much. A mainframe library holds members of every kind
 * side by side and nothing in a member's name says which it is, so a member must be claimed by one
 * reader and no more, and the shapes there is no reader for — the plain control cards — must be
 * claimed by none. A reader that quietly takes one of those reports something plausible about a file
 * it cannot read.
 * <p>
 * Gated on {@code JCL_CORPUS}, the variable the readers reached through a job already use, since the
 * fixtures are repositories of that estate.
 */
@EnabledIfEnvironmentVariable(named = "JCL_CORPUS", matches = ".+")
class FixtureCoverageTest {

    @Test
    void everyMemberOfMainframeFixturesIsReadByOneReaderOrNone() throws IOException {
        Coverage coverage = coverage(Corpus.MAINFRAME_FIXTURES);

        assertThat(coverage.claimedTwice()).isEmpty();
        assertThat(coverage.failures()).isEmpty();
        // A reader that stops accepting the members written for it fails nothing else here.
        assertThat(coverage.read().keySet()).containsExactlyInAnyOrderElementsOf(readers().keySet());
        assertThat(coverage.unread()).containsExactly(
          // The repository's own licence, which is not a member of any library.
          entry("(none)", 1),
          // The IEBGENER, DSN and parm cards of claims/ctlcard, beside the sort, IDCAMS, AMBLIST and
          // Db2 utility decks that do have readers: a member opening with nothing recognisable stays
          // plain.
          entry(".ctl", 8),
          entry(".md", 2));
    }

    @Test
    void everyMemberOfTheEndevorFixturesIsReadByOneReaderOrNone() throws IOException {
        Coverage coverage = coverage(Corpus.ENDEVOR_FIXTURES);

        assertThat(coverage.claimedTwice()).isEmpty();
        assertThat(coverage.failures()).isEmpty();
        assertThat(coverage.read()).containsExactly(entry("JCL", 18), entry("sort", 2));
        // The licence, the README and the script that generates the rest.
        assertThat(coverage.unread()).containsExactly(entry("(none)", 1), entry(".md", 1), entry(".py", 1));
    }

    private record Coverage(List<String> claimedTwice, List<String> failures, Map<String, Integer> read,
                            Map<String, Integer> unread) {
    }

    private static Coverage coverage(String name) throws IOException {
        Path fixture = Corpus.fixture(Path.of(System.getenv("JCL_CORPUS")), name);
        Map<String, Parser> readers = readers();
        List<String> claimedTwice = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        Map<String, Integer> read = new TreeMap<>();
        Map<String, Integer> unread = new TreeMap<>();
        for (Path member : members(fixture)) {
            String path = fixture.relativize(member).toString();
            List<String> claims = readers.entrySet().stream()
              .filter(reader -> reader.getValue().accept(member))
              .map(Map.Entry::getKey)
              .collect(toList());
            if (claims.isEmpty()) {
                unread.merge(extension(member), 1, Integer::sum);
                continue;
            }
            if (claims.size() > 1) {
                claimedTwice.add(path + ": " + String.join(" and ", claims));
                continue;
            }
            String reader = claims.getFirst();
            read.merge(reader, 1, Integer::sum);
            String failure = readBack(readers.get(reader), fixture, member);
            if (failure != null) {
                failures.add(path + " [" + reader + "]: " + failure);
            }
        }

		IO.println(name + " members read, by reader:");
        read.forEach((reader, count) -> System.out.printf("  %-24s %3d%n", reader, count));
		IO.println("no reader:");
        unread.forEach((extension, count) -> System.out.printf("  %-24s %3d%n", extension, count));
        claimedTwice.forEach(member -> IO.println("  claimed twice: " + member));
        failures.forEach(failure -> IO.println("  " + failure));
        return new Coverage(claimedTwice, failures, read, unread);
    }

    private static Map<String, Parser> readers() {
        Map<String, Parser> readers = new LinkedHashMap<>();
        readers.put("COBOL", CobolParser.builder().build());
        readers.put("copybook", CopybookParser.builder().build());
        readers.put("BMS", BmsParser.builder().build());
        readers.put("JCL", JclParser.builder().build());
        readers.put("Control-M", ControlMParser.builder().build());
        readers.put("bind", BindParser.builder().build());
        readers.put("sort", SortParser.builder().build());
        readers.put("IDCAMS", IdcamsParser.builder().build());
        readers.put("Db2 utility", UtilityParser.builder().build());
        readers.put("link-edit", LinkEditParser.builder().build());
        readers.put("DB2 DDL", Db2Parser.builder().build());
        readers.put("IMS gen", ImsParser.builder().build());
        readers.put("assembler", AssemblerParser.builder().build());
        // The scripts, run books, SAS members and listings are one reader: what each of them is
        // comes from its path rather than from having been parsed as its own language.
        readers.put("text", Corpus.plainTextReader());
        return readers;
    }

    private static List<Path> members(Path fixture) throws IOException {
        try (Stream<Path> paths = Files.walk(fixture)) {
            return paths
              .filter(Files::isRegularFile)
              .filter(p -> Corpus.isSource(fixture.relativize(p)))
              .sorted()
              .collect(toList());
        }
    }

    private static String extension(Path member) {
        String name = member.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "(none)" : name.substring(dot);
    }

    /**
     * Why a member a reader took did not read, or null when it did.
     */
    private static @Nullable String readBack(Parser reader, Path fixture, Path member) throws IOException {
        List<SourceFile> parsed = reader
          .parseInputs(Corpus.inputs(singletonList(member)), fixture, new InMemoryExecutionContext())
          .collect(toList());
        if (parsed.size() != 1) {
            return parsed.size() + " source files from one member";
        }
        if (parsed.getFirst() instanceof ParseError) {
            return "did not parse";
        }
        return new String(Files.readAllBytes(member)).equals(parsed.getFirst().printAll()) ?
          null : "did not print back";
    }
}
