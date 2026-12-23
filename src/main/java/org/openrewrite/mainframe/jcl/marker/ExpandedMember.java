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
package org.openrewrite.mainframe.jcl.marker;

import lombok.Value;
import lombok.With;
import org.jspecify.annotations.Nullable;
import org.openrewrite.marker.Marker;

import java.util.List;
import java.util.UUID;

/**
 * Marks the {@code EXEC} or {@code INCLUDE} statement that named a member, and says which member it
 * resolved to or why it resolved to none. Which of the two statements it is, is read from the
 * statement's own operation.
 * <p>
 * When the member was found its body follows as a {@link org.openrewrite.mainframe.jcl.tree.Jcl.Expansion};
 * when it was not, this marker is all there is to say so, and a job whose procedures are missing is
 * exactly what a portfolio with a gap in it looks like.
 */
@With
@Value
public class ExpandedMember implements Marker {
    UUID id;

    Status status;

    /**
     * The member named, e.g. {@code CLMBATCH} or {@code @JOBCARD}.
     */
    String memberName;

    /**
     * The member expanded, or the job found where a procedure was expected: its path from the
     * repository root, separated by {@code /}.
     */
    @Nullable
    String sourcePath;

    /**
     * The {@code JCLLIB} library the member was found in. Null when it was written in-stream or found
     * by its name alone, because no library the job names is known to hold it.
     */
    @Nullable
    String dataSet;

    /**
     * Found in a library after {@code JCLLIB} libraries whose contents are not known, any of which
     * might have held a member of the same name first.
     */
    boolean afterUnknownLibraries;

    /**
     * The members it could be, when {@link Status#AMBIGUOUS}, as {@link #sourcePath} names one.
     */
    @Nullable
    List<String> candidates;

    public enum Status {
        /** Found and expanded. */
        EXPANDED,
        /** Written in this member as a {@code PROC}/{@code PEND} pair, and expanded. */
        IN_STREAM,
        /** Not in the repository. */
        MISSING,
        /** Not in any library known to the job, and more than one member of the repository has the name. */
        AMBIGUOUS,
        /** The first member found is a job, which JES rejects as a procedure or INCLUDE group. */
        NOT_A_PROCEDURE,
        /** A member already being expanded, or nested past the 15 levels JES allows. */
        NESTING_LIMIT
    }
}
