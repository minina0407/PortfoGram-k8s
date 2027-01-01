package com.api.localportfogram.batch.job;

import com.api.localportfogram.auth.utils.SecurityConfig;
import com.api.localportfogram.auth.utils.WebConfig;
import com.api.localportfogram.config.SwaggerConfig;
import com.api.localportfogram.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.RunIdIncrementer;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.batch.autoconfigure.JobExecutionExitCodeGenerator;
import org.springframework.boot.batch.autoconfigure.JobLauncherApplicationRunner;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.url=jdbc:h2:mem:batch",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.database=h2", "spring.batch.jdbc.initialize-schema=always",
        "spring.data.redis.password=", "jwt.secret=${test.key}", "jwt.refreshSecret=${test.key}",
        "test.key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
class PortfolioStatsJobTest {
    @MockitoBean
    UserRepository users;

    @Test
    void registersIncrementingJobWithoutServletConfiguration(@Autowired ApplicationContext context) {
        assertThat(context.getBeansOfType(SecurityConfig.class)).isEmpty();
        assertThat(context.getBeansOfType(WebConfig.class)).isEmpty();
        assertThat(context.getBeansOfType(SwaggerConfig.class)).isEmpty();
        Job job = context.getBean("portfolioStatsSummaryJob", Job.class);
        assertThat(job.getName()).isEqualTo("portfolioStatsSummaryJob");
        var incrementer = job.getJobParametersIncrementer();
        assertThat(incrementer).isInstanceOf(RunIdIncrementer.class);
        var first = incrementer.getNext(new JobParameters());
        assertThat(first.getLong("run.id")).isEqualTo(1L);
        assertThat(incrementer.getNext(first).getLong("run.id")).isEqualTo(2L);
    }

    @Test
    void bootRunsOnceThenCreatesNewInstancesAndReportsFailure(
            @Autowired JobLauncherApplicationRunner runner,
            @Autowired JobRepository repository,
            @Autowired JobExecutionExitCodeGenerator exitCode) throws Exception {
        String name = "portfolioStatsSummaryJob";
        assertThat(repository.getJobInstances(name, 0, 10)).hasSize(1);
        assertThat(exitCode.getExitCode()).isZero();

        runner.run(new DefaultApplicationArguments());
        assertThat(repository.getJobInstances(name, 0, 10)).hasSize(2);
        assertThat(exitCode.getExitCode()).isZero();

        when(users.count()).thenThrow(new IllegalStateException("simulated count failure"));
        runner.run(new DefaultApplicationArguments());
        assertThat(repository.getJobInstances(name, 0, 10)).hasSize(3);
        assertThat(exitCode.getExitCode()).isNotZero();
    }
}
