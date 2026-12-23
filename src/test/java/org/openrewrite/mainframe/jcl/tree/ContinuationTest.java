/*
 * Copyright 2025 the original author or authors.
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
package org.openrewrite.mainframe.jcl.tree;

import org.junit.jupiter.api.Test;
import org.openrewrite.mainframe.jcl.trait.Job;
import org.openrewrite.test.RewriteTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.mainframe.jcl.tree.ParserAssertions.jcl;

class ContinuationTest implements RewriteTest {

    @Test
    void splitByParam() {
        rewriteRun(
          jcl(
            """
            //Name DD DSNAME=DS4,UNIT=3380,VOL=SER=111112,
            //      DISP=(NEW,KEEP),SPACE=(TRK,(5,1,2))
            """
          )
        );
    }

    @Test
    void endCommaWithWhitespace() {
        rewriteRun(
          jcl(
            """
            //Name DD DSNAME=DS4,UNIT=3380,VOL=SER=111112         ,
            //      DISP=(NEW,KEEP),SPACE=(TRK,(5,1,2))
            """
          )
        );
    }

    @Test
    void commentAreas() {
        rewriteRun(
          jcl(
            """
            //Name DD DSNAME=DS4,                                                   commentArea
            //        UNIT=3380,                                                    commentArea
            //        VOL=SER=111112         ,                                      commentArea
            //        DISP=(NEW,KEEP),SPACE=(TRK,                                   commentArea
            //                              (5,1,2))                                commentArea
            """
          )
        );
    }

    @Test
    void blankLabelsAndContinuations() {
        rewriteRun(
          jcl(
            """
            //DUMPCHK  JOB 'accounting_info',MSGLEVEL=(1,1)
            //DUMPCHK  PROC
            //DUMPCHK  EXEC PGM=DMPCHKO,REGION=5M,PARM='/&SG,&JDATE,&DAY'
            //STEPLIB  DD DSN=JCR.PGM.LOAD,DISP=SHR
            //CDS      DD DSN=DATAMGT.CDS,DISP=SHR
            //         DD DSN=DATAMGT.CDS.CLEAR,DISP=SHR
            //         DD DSN=DATAMGT.CDS.Y43DUMPS,DISP=SHR
            //Name DD DSNAME=DS4,UNIT=3380,VOL=SER=111112,
            //      DISP=(NEW,KEEP),SPACE=(TRK,(5,1,2))
            //LOG      DD DSN=SYS1.TSODUMP.LOG,DISP=SHR
            //SYSPRINT DD SYSOUT=*
            //         PEND
            //         EXEC DUMPCHK
            """
          )
        );
    }

    @Test
    void aJclLibOrderContinuedAcrossCardsIsOneList() {
        rewriteRun(
          jcl(
            """
            //LIBS     JCLLIB ORDER=(SHOP.S2.BATCHA.JCLPROC.SOL,
            //             SHOP.S2.SHARED.INCLUDE.SOL)
            """,
            spec -> spec.afterRecipe(cu -> {
                var jcllib = (Jcl.JobControlStatement) cu.getStatements().getFirst();
                assertThat(jcllib.getParameters()).singleElement();
                assertThat(jcllib.getParameter("ORDER").getValueText())
                  .isEqualTo("(SHOP.S2.BATCHA.JCLPROC.SOL,SHOP.S2.SHARED.INCLUDE.SOL)");
            })
          )
        );
    }

    @Test
    void aKeywordAfterTheContinuedListIsItsOwnParameter() {
        rewriteRun(
          jcl(
            """
            //IN       DD DCB=(RECFM=FB,
            //            LRECL=80),DISP=SHR
            """,
            spec -> spec.afterRecipe(cu -> {
                var dd = (Jcl.JobControlStatement) cu.getStatements().getFirst();
                assertThat(dd.getParameters()).hasSize(2);
                assertThat(dd.getParameter("DCB").getValueText()).isEqualTo("(RECFM=FB,LRECL=80)");
                assertThat(dd.getParameter("DISP").getValueText()).isEqualTo("SHR");
            })
          )
        );
    }

    @Test
    void aListContinuedOverThreeCardsIsOneValue() {
        rewriteRun(
          jcl(
            """
            //LIBS     JCLLIB ORDER=(A.PROC,
            //             B.PROC,
            //             C.PROC)
            """,
            spec -> spec.afterRecipe(cu -> {
                var jcllib = (Jcl.JobControlStatement) cu.getStatements().getFirst();
                assertThat(jcllib.getParameter("ORDER").getValueText()).isEqualTo("(A.PROC,B.PROC,C.PROC)");
            })
          )
        );
    }

    @Test
    void aCommentBeforeTheContinuationIsNotPartOfTheValue() {
        rewriteRun(
          jcl(
            """
            //LIBS     JCLLIB ORDER=(A.PROC,     LIBRARIES
            //             B.PROC)
            """,
            spec -> spec.afterRecipe(cu -> {
                var jcllib = (Jcl.JobControlStatement) cu.getStatements().getFirst();
                assertThat(jcllib.getParameter("ORDER").getValueText()).isEqualTo("(A.PROC,B.PROC)");
            })
          )
        );
    }

    @Test
    void aContinuedListIsReadAsEveryLibraryOfTheJob() {
        rewriteRun(
          jcl(
            """
            //NIGHTLY  JOB (ACCT),'NIGHTLY'
            //LIBS     JCLLIB ORDER=(SHOP.S2.BATCHA.JCLPROC.SOL,
            //             SHOP.S2.SHARED.INCLUDE.SOL)
            """,
            spec -> spec.afterRecipe(cu ->
                assertThat(new Job.Matcher().lower(cu).findFirst()).hasValueSatisfying(job ->
                  assertThat(job.getProcedureLibraries())
                    .containsExactly("SHOP.S2.BATCHA.JCLPROC.SOL", "SHOP.S2.SHARED.INCLUDE.SOL")))
          )
        );
    }
}
