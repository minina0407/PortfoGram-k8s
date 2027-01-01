package com.api.localportfogram.portfolio.service;


import com.api.localportfogram.Image.dto.Image;
import com.api.localportfogram.Image.dto.Images;
import com.api.localportfogram.Image.service.PortfolioImageService;
import com.api.localportfogram.exception.dto.BadRequestException;
import com.api.localportfogram.exception.dto.ExceptionEnum;
import com.api.localportfogram.portfolio.dto.Portfolio;
import com.api.localportfogram.portfolio.dto.PortfolioImage;
import com.api.localportfogram.portfolio.entity.PortfolioEntity;
import com.api.localportfogram.portfolio.entity.PortfolioImageEntity;
import com.api.localportfogram.portfolio.repository.PortfolioRepository;
import com.api.localportfogram.user.entity.UserEntity;
import com.api.localportfogram.user.service.FollowService;
import com.api.localportfogram.user.service.UserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class PortfolioService {
    private final PortfolioRepository portfolioRepository;
    private final UserService userService;
    private final PortfolioImageService portfolioImageService;
    private final RedisTemplate<String, Object> redisTemplate;
    private final StringRedisTemplate stringRedisTemplate;
    private final FollowService followService;
    private final ObjectMapper objectMapper;

    @Transactional
    public Portfolio savePortfolio(String content, List<MultipartFile> imageFiles) {
        if (content == null || content.trim().isEmpty()) {
            throw new BadRequestException(ExceptionEnum.REQUEST_PARAMETER_INVALID, "컨텐츠 내용을 입력해주세요");
        }

        if (imageFiles == null || imageFiles.isEmpty()) {
            throw new BadRequestException(ExceptionEnum.REQUEST_PARAMETER_INVALID, "이미지가 없습니다.");
        }

        UserEntity user = userService.getMyUserWithAuthorities();
        PortfolioEntity portfolioEntity = PortfolioEntity.builder()
                .user(user)
                .content(content)
                .build();

        PortfolioEntity savedPortfolioEntity = portfolioRepository.save(portfolioEntity);

        Images uploadedImages = portfolioImageService.uploadImage(imageFiles);
        List<Image> imageList = uploadedImages.getImages();
        for (Image image : imageList) {
            PortfolioImageEntity portfolioImageEntity = PortfolioImageEntity.builder()
                    .image(image.toImageEntity())
                    .portfolio(savedPortfolioEntity)
                    .build();
            savedPortfolioEntity.addImage(portfolioImageEntity);
        }

        cacheLatestPortfolioForUser(user.getId().toString(), savedPortfolioEntity.getId());

        List<Long> followerIds = followService.getFollowerIds(user.getId());
        cacheNewPortfolioForFollowers(savedPortfolioEntity.getId().toString(), followerIds, savedPortfolioEntity.getCreatedAt().getTime());

        return Portfolio.fromEntity(savedPortfolioEntity);
    }

    private void cacheLatestPortfolioForUser(String userId, Long portfolioId) {
        String redisKey = "user:" + userId + ":portfolios";
        double timestamp = System.currentTimeMillis();

        stringRedisTemplate.opsForZSet().add(redisKey, portfolioId.toString(), timestamp);
    }

    private void cacheNewPortfolioForFollowers(String newPortfolioId, List<Long> followerIds, double timestamp) {
        followerIds.forEach(followerId -> {
            String redisKey = "user:" + followerId + ":portfolios";
            stringRedisTemplate.opsForZSet().add(redisKey, newPortfolioId, timestamp);
        });
    }

    public Page<Portfolio> getLatestPortfolios(UserEntity userEntity, Pageable pageable) {

        String redisKeyForCurrentUserFollowings = "user:" + userEntity.getId() + ":portfolios";
        Set<String> portfolioIds = stringRedisTemplate.opsForZSet().reverseRange(redisKeyForCurrentUserFollowings, 0, -1);

        List<Long> followedUserIdsAsLong = portfolioIds.stream()
                .map(Long::parseLong)
                .collect(Collectors.toList());

        Page<PortfolioEntity> portfolioEntityPage = portfolioRepository.findByIdIn(followedUserIdsAsLong, pageable);

        if (portfolioEntityPage.isEmpty()) {
            throw new BadRequestException(ExceptionEnum.RESPONSE_NOT_FOUND, "사용자의 포트폴리오가 없습니다.");
        }
        Page<Portfolio> portfolio = portfolioEntityPage.map(Portfolio::fromEntity);
        return portfolio;
    }

    @Transactional(readOnly = true)
    public Portfolio getPortfolioById(Long portfolioId) {
        String redisKey = "portfolio:" + portfolioId;
        // 값 직렬화에 타입 정보가 없어 캐시 적중 시 LinkedHashMap으로 읽히므로 Portfolio로 변환
        Object cached = redisTemplate.opsForValue().get(redisKey);
        Portfolio portfolio = cached == null ? null : objectMapper.convertValue(cached, Portfolio.class);

        if (portfolio == null) {
            PortfolioEntity portfolioEntity = portfolioRepository.findPortfolioEntityById(portfolioId)
                    .orElseThrow(() -> new BadRequestException(ExceptionEnum.RESPONSE_NOT_FOUND, "포트폴리오를 찾을 수 없습니다."));
            List<PortfolioImage> portfolioImage = portfolioEntity.getPortfolioImages()
                    .stream()
                    .map(PortfolioImage::fromEntity)
                    .collect(Collectors.toList());

            portfolio = Portfolio.builder()
                    .id(portfolioEntity.getId())
                    .userId(portfolioEntity.getUser().getId())
                    .content(portfolioEntity.getContent())
                    .portfolioImages(portfolioImage)
                    .createdAt(portfolioEntity.getCreatedAt())
                    .build();

            redisTemplate.opsForValue().set(redisKey, portfolio);
        }

        return portfolio;
    }

    @Transactional(readOnly = true)
    public Page<Portfolio> getAllPortfolios(Pageable pageable) {
        Page<PortfolioEntity> portfolioEntities = portfolioRepository.findAll(pageable);

        if (portfolioEntities.isEmpty()) {
            throw new BadRequestException(ExceptionEnum.RESPONSE_NOT_FOUND, "포트폴리오가 없습니다.");
        }

        Page<Portfolio> portfolios = portfolioEntities.map(Portfolio::fromEntity);

        return portfolios;
    }

    @Transactional
    public Portfolio updatePortfolio(Long id, Portfolio portfolioRequest) {
        UserEntity user = userService.getMyUserWithAuthorities();
        PortfolioEntity portfolioEntity = portfolioRepository.findById(id)
                .orElseThrow(() -> new BadRequestException(ExceptionEnum.RESPONSE_NOT_FOUND, "포트폴리오를 찾을 수 없습니다."));

        if (!portfolioEntity.getUser().getId().equals(user.getId())) {
            throw new BadRequestException(ExceptionEnum.RESPONSE_UNAUTHORIZED, "포트폴리오를 수정할 권한이 없습니다.");
        }

        if (portfolioRequest.getContent() != null && !portfolioRequest.getContent().isEmpty()) {
            // 게시글 내용 업데이트만 가능하게 함
            portfolioEntity.updateContent(portfolioRequest.getContent());
            PortfolioEntity updatedPortfolio = portfolioRepository.save(portfolioEntity);
            return Portfolio.fromEntity(updatedPortfolio);
        } else {
            throw new BadRequestException(ExceptionEnum.REQUEST_PARAMETER_MISSING, "컨텐츠가 없습니다.");
        }
    }

    @Transactional
    public void deletePortfolio(Long id) {
        UserEntity user = userService.getMyUserWithAuthorities();
        PortfolioEntity portfolioEntity = portfolioRepository.findById(id)
                .orElseThrow(() -> new BadRequestException(ExceptionEnum.RESPONSE_NOT_FOUND, "포트폴리오를 찾을 수 없습니다."));

        if (!portfolioEntity.getUser().getId().equals(user.getId())) {
            throw new BadRequestException(ExceptionEnum.RESPONSE_UNAUTHORIZED, "포트폴리오를 삭제할 권한이 없습니다.");
        }

        portfolioRepository.delete(portfolioEntity);
    }
}
