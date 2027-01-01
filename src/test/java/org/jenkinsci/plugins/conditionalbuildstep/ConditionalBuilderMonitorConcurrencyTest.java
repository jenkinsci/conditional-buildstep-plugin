package org.jenkinsci.plugins.conditionalbuildstep;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.AbstractProject;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.queue.QueueTaskFuture;
import hudson.tasks.BuildStep;
import hudson.tasks.BuildStepDescriptor;
import hudson.tasks.BuildStepMonitor;
import hudson.tasks.Builder;
import org.jenkins_ci.plugins.run_condition.BuildStepRunner;
import org.jenkins_ci.plugins.run_condition.core.BooleanCondition;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression test: a wrapped step requiring {@link BuildStepMonitor#STEP}
 * synchronization must not execute in two concurrent builds at once, even
 * though the {@link ConditionalBuilder} container itself reports
 * {@code NONE}. This only holds if {@link BuilderChain} runs each wrapped
 * step through its own monitor service.
 */
@WithJenkins
class ConditionalBuilderMonitorConcurrencyTest {

    /**
     * A step requiring {@link BuildStepMonitor#STEP} synchronization that
     * blocks until released, recording how many builds execute it at once.
     */
    public static class BlockingStep extends Builder {
        static final AtomicInteger concurrent = new AtomicInteger();
        static final AtomicInteger maxConcurrent = new AtomicInteger();
        static final AtomicInteger entries = new AtomicInteger();
        static volatile CountDownLatch entered = new CountDownLatch(1);
        static volatile CountDownLatch release = new CountDownLatch(1);

        @Override
        public BuildStepMonitor getRequiredMonitorService() {
            return BuildStepMonitor.STEP;
        }

        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                throws InterruptedException {
            int now = concurrent.incrementAndGet();
            maxConcurrent.accumulateAndGet(now, Math::max);
            entries.incrementAndGet();
            entered.countDown();
            try {
                // Generous timeout: the test thread may spend up to ~30s
                // observing the second build waiting at the checkpoint
                // before it releases this latch in its finally block.
                return release.await(120, TimeUnit.SECONDS);
            } finally {
                concurrent.decrementAndGet();
            }
        }

        @TestExtension
        public static class DescriptorImpl extends BuildStepDescriptor<Builder> {
            @Override
            public boolean isApplicable(Class<? extends AbstractProject> jobType) {
                return true;
            }

            @Override
            public String getDisplayName() {
                return "Blocking step (test)";
            }
        }
    }

    @Test
    void stepMonitorPreventsOverlapAcrossConcurrentBuilds(JenkinsRule j) throws Exception {
        BlockingStep.concurrent.set(0);
        BlockingStep.maxConcurrent.set(0);
        BlockingStep.entries.set(0);
        BlockingStep.entered = new CountDownLatch(1);
        BlockingStep.release = new CountDownLatch(1);

        j.jenkins.setNumExecutors(2);
        FreeStyleProject p = j.createFreeStyleProject();
        p.setConcurrentBuild(true);
        ConditionalBuilder conditional = new ConditionalBuilder(
                new BooleanCondition("true"), new BuildStepRunner.Run(),
                Collections.<BuildStep>singletonList(new BlockingStep()));
        p.getBuildersList().add(conditional);

        QueueTaskFuture<FreeStyleBuild> first = p.scheduleBuild2(0);
        QueueTaskFuture<FreeStyleBuild> second = null;
        try {
            assertTrue(BlockingStep.entered.await(60, TimeUnit.SECONDS),
                    "first build never entered the blocking step");

            second = p.scheduleBuild2(0);
            FreeStyleBuild secondBuild = second.waitForStart();
            // waitForStart only proves the second build started, not that it
            // reached the wrapped step. Poll its log for the checkpoint
            // wait message core prints when BuildStepMonitor.STEP blocks
            // (hudson.model.Messages: "{0} is waiting for a checkpoint on
            // {1}", with {0} the step's display name and {1} the previous
            // build, e.g. "Blocking step (test) is waiting for a
            // checkpoint on test0 #1"). Seeing it proves the
            // second build arrived at the step's monitor and is being held
            // there while the first build still executes the step. If the
            // chain ever regresses to calling perform directly, the second
            // build enters the step instead and entries exceeds 1.
            String waiting = "Blocking step (test) is waiting for a checkpoint on";
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            boolean observedWaiting = false;
            while (System.nanoTime() < deadline) {
                if (BlockingStep.entries.get() > 1) {
                    break;
                }
                if (secondBuild.getLog().contains(waiting)) {
                    observedWaiting = true;
                    break;
                }
                Thread.sleep(100);
            }
            assertEquals(1, BlockingStep.entries.get(),
                    "STEP step entered by second build while first was still executing it");
            assertTrue(observedWaiting,
                    "second build never reported waiting at the STEP checkpoint; log was:\n"
                            + secondBuild.getLog());
            assertEquals(1, BlockingStep.concurrent.get(),
                    "STEP step executed in two builds at once");
            assertEquals(1, BlockingStep.maxConcurrent.get());
        } finally {
            // Always release the first build, even if an assertion above
            // failed, so it does not sit in the latch until its timeout.
            BlockingStep.release.countDown();
        }

        j.assertBuildStatusSuccess(first);
        j.assertBuildStatusSuccess(second);
        assertEquals(1, BlockingStep.maxConcurrent.get(),
                "STEP step overlapped across concurrent builds");
        assertEquals(2, BlockingStep.entries.get(),
                "both builds should eventually execute the step");
    }
}
