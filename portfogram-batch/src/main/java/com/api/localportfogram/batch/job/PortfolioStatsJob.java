package com.api.localportfogram.batch.job;

import com.api.localportfogram.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.RunIdIncrementer;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;

@Slf4j
@Configuration
@RequiredArgsConstructor
public class PortfolioStatsJob {

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final UserRepository userRepository;

    @Bean
    public Job portfolioStatsSummaryJob() {
        return new JobBuilder("portfolioStatsSummaryJob", jobRepository)
                .incrementer(new RunIdIncrementer())
                .start(collectStatsStep())
                .build();
    }

    @Bean
    public Step collectStatsStep() {
        return new StepBuilder("collectStatsStep", jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    Instant executedAt = Instant.now();
                    long userCount = userRepository.count();
                    contribution.incrementWriteCount(1);
                    chunkContext.getStepContext().getStepExecution().getExecutionContext()
                            .putLong("totalUsers", userCount);
                    chunkContext.getStepContext().getStepExecution().getExecutionContext()
                            .putString("executedAt", executedAt.toString());
                    log.info("[batch] portfolioStatsSummaryJob completed: executedAt={}, totalUsers={}",
                            executedAt, userCount);
                    return RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
    }
}
