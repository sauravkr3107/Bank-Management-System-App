package crest;

import java.util.UUID;
import org.springframework.data.domain.*;
import org.springframework.data.repository.Repository;

interface NotificationRepository extends Repository<Notification,Long> {
    Slice<Notification> findByOwnerAccountOrderByIdDesc(UUID account,Pageable page);
    long countByOwnerAccountAndSeenFalse(UUID account);

}
