package ir.vigoapp.order.repository;

import ir.vigoapp.order.entity.PlanOrderEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface PlanOrderRepository extends Repository<PlanOrderEntity, Long>, JpaSpecificationExecutor<PlanOrderEntity> {
    Optional<PlanOrderEntity> findByPurchaseReference(long purchaseReference);

    Optional<PlanOrderEntity> findById(long orderId);

    Optional<PlanOrderEntity> findByIdAndAthleteId(long orderId, long athleteId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from PlanOrderEntity o where o.id = :orderId and o.athleteId = :athleteId")
    Optional<PlanOrderEntity> lockOwnedOrder(@Param("orderId") long orderId, @Param("athleteId") long athleteId);

    @Modifying
    @Query(value = """
            INSERT INTO plan_orders (purchase_reference, athlete_id, plan_id, coach_id,
                quote_title, quote_amount, quote_currency, quote_duration_days, status)
            VALUES (:purchaseReference, :athleteId, :planId, :coachId, :title, :amount, :currency, :durationDays, 'CREATED')
            ON CONFLICT (purchase_reference) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("purchaseReference") long purchaseReference, @Param("athleteId") long athleteId,
                       @Param("planId") long planId, @Param("coachId") long coachId, @Param("title") String title,
                       @Param("amount") long amount, @Param("currency") String currency,
                       @Param("durationDays") int durationDays);
}
