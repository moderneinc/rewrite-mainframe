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

import org.jspecify.annotations.Nullable;
import org.openrewrite.mainframe.jcl.tree.Jcl;
import org.openrewrite.mainframe.jcl.tree.Statement;

import java.nio.file.Path;
import java.util.*;

import static java.util.Collections.emptySet;

/**
 * Which folder of a repository holds each library a {@code JCLLIB ORDER=} names, worked out from the
 * repository itself, and the members of each folder by member name.
 * <p>
 * An export keeps a library's members in a folder but does not say which library the folder is. Two
 * things in the repository do. A folder whose every path segment is a qualifier of the library's
 * name is named for it, as {@code BATCHA/BATCHA/JCLPROC} is for {@code SHOP.S2.BATCHA.JCLPROC.SOL}.
 * And the jobs whose {@code JCLLIB} names that library alone call only names some folders hold, so
 * those folders are the evidence. A library maps to a folder when one is named and the evidence
 * allows it, or when none is named and the evidence leaves exactly one; otherwise it maps to none, and
 * a search falls back to the member name.
 */
public final class LibraryMapping {

    private final Map<Path, Jcl.CompilationUnit> members;
    private final Map<Path, Map<String, Path>> folders;
    private final Map<String, Path> folderOf;

    private LibraryMapping(Map<Path, Jcl.CompilationUnit> members, Map<Path, Map<String, Path>> folders,
                           Map<String, Path> folderOf) {
        this.members = members;
        this.folders = folders;
        this.folderOf = folderOf;
    }

    /**
     * @param members every member, keyed by its path relative to the repository root.
     */
    public static LibraryMapping derive(Map<Path, Jcl.CompilationUnit> members) {
        Map<Path, Map<String, Path>> folders = new TreeMap<>();
        members.keySet().forEach(path -> folders
                .computeIfAbsent(folderOf(path), f -> new TreeMap<>())
                .put(memberName(path), path));

        Set<String> searched = new TreeSet<>();
        Map<String, Set<String>> calledAlone = new HashMap<>();
        for (Jcl.CompilationUnit cu : members.values()) {
            List<String> order = new ArrayList<>();
            Set<String> inStream = new HashSet<>();
            Set<String> calls = new HashSet<>();
            for (Statement statement : cu.getStatements()) {
                if (!(statement instanceof Jcl.JobControlStatement)) {
                    continue;
                }
                Jcl.JobControlStatement s = (Jcl.JobControlStatement) statement;
                if (s.isOperation("JCLLIB") && s.getParameter("ORDER") != null) {
                    order.addAll(Operands.list(s.getParameter("ORDER").getValueText()));
                } else if (s.isOperation("PROC")) {
                    inStream.add(s.getSimpleName().toUpperCase(Locale.ROOT));
                } else if (s.isOperation("INCLUDE") && s.getParameter("MEMBER") != null) {
                    calls.add(s.getParameter("MEMBER").getValueText().toUpperCase(Locale.ROOT));
                } else if (s.isOperation("EXEC") && s.getParameter("PGM") == null) {
                    Jcl.KeywordParameter proc = s.getParameter("PROC");
                    Jcl.PositionalParameter positional = s.getPositionalParameter();
                    if (proc != null) {
                        calls.add(proc.getValueText().toUpperCase(Locale.ROOT));
                    } else if (positional != null) {
                        calls.add(positional.getValueText().toUpperCase(Locale.ROOT));
                    }
                }
            }
            calls.removeAll(inStream);
            calls.removeIf(LibraryMapping::isSymbolic);
            for (String dataSet : order) {
                if (!isSymbolic(dataSet)) {
                    searched.add(dataSet.toUpperCase(Locale.ROOT));
                }
            }
            if (order.size() == 1 && !isSymbolic(order.get(0))) {
                calledAlone.computeIfAbsent(order.get(0).toUpperCase(Locale.ROOT), d -> new HashSet<>()).addAll(calls);
            }
        }

        Map<String, Path> folderOf = new HashMap<>();
        for (String dataSet : searched) {
            List<String> qualifiers = Arrays.asList(dataSet.split("\\."));
            List<Path> named = new ArrayList<>();
            for (Path folder : folders.keySet()) {
                if (isNamedFor(folder, qualifiers)) {
                    named.add(folder);
                }
            }
            // The folders holding every name the library's own jobs call, or null when they call
            // nothing the repository holds.
            Set<Path> evidenced = null;
            for (String name : calledAlone.getOrDefault(dataSet, emptySet())) {
                Set<Path> holders = new HashSet<>();
                folders.forEach((folder, byName) -> {
                    Path member = byName.get(name);
                    if (member != null && !isJob(members.get(member))) {
                        holders.add(folder);
                    }
                });
                if (holders.isEmpty()) {
                    continue;
                }
                if (evidenced == null) {
                    evidenced = holders;
                } else {
                    evidenced.retainAll(holders);
                }
            }

            Path folder = null;
            if (named.size() == 1) {
                if (evidenced == null || evidenced.contains(named.get(0))) {
                    folder = named.get(0);
                }
            } else if (named.isEmpty() && evidenced != null && evidenced.size() == 1) {
                folder = evidenced.iterator().next();
            }
            if (folder != null) {
                folderOf.put(dataSet, folder);
            }
        }
        return new LibraryMapping(members, folders, folderOf);
    }

    @Nullable
    Path folderOf(String dataSet) {
        return folderOf.get(dataSet.toUpperCase(Locale.ROOT));
    }

    @Nullable
    Path find(Path folder, String memberName) {
        Map<String, Path> byName = folders.get(folder);
        return byName == null ? null : byName.get(memberName.toUpperCase(Locale.ROOT));
    }

    /**
     * The members under a name, in any folder, that could be a procedure or an INCLUDE group.
     */
    List<Path> candidates(String memberName) {
        List<Path> candidates = new ArrayList<>();
        for (Map<String, Path> byName : folders.values()) {
            Path member = byName.get(memberName.toUpperCase(Locale.ROOT));
            if (member != null && !isJob(members.get(member))) {
                candidates.add(member);
            }
        }
        return candidates;
    }

    Jcl.CompilationUnit get(Path member) {
        return members.get(member);
    }

    static boolean isJob(Jcl.CompilationUnit cu) {
        for (Statement statement : cu.getStatements()) {
            if (statement instanceof Jcl.JobControlStatement &&
                ((Jcl.JobControlStatement) statement).isOperation("JOB")) {
                return true;
            }
        }
        return false;
    }

    static boolean isSymbolic(String text) {
        return text.contains("&") || text.contains("%%");
    }

    /**
     * The member name a reference resolves against: the file name without its extension.
     */
    static String memberName(Path path) {
        String fileName = path.getFileName().toString();
        int dot = fileName.lastIndexOf('.');
        return (dot < 0 ? fileName : fileName.substring(0, dot)).toUpperCase(Locale.ROOT);
    }

    private static Path folderOf(Path member) {
        Path parent = member.getParent();
        return parent == null ? member.getFileSystem().getPath("") : parent;
    }

    private static boolean isNamedFor(Path folder, List<String> qualifiers) {
        if (folder.toString().isEmpty()) {
            return false;
        }
        for (Path segment : folder) {
            if (!qualifiers.contains(segment.toString().toUpperCase(Locale.ROOT))) {
                return false;
            }
        }
        return true;
    }
}
