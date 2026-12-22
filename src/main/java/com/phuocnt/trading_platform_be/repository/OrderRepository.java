package com.phuocnt.trading_platform_be.repository;

import com.phuocnt.trading_platform_be.entity.Order;
import com.phuocnt.trading_platform_be.entity.User;
import com.phuocnt.trading_platform_be.enums.OrderMode;
import com.phuocnt.trading_platform_be.enums.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {
    @EntityGraph(attributePaths = "coin")
    List<Order> findByUserOrderByCreatedAtDescIdDesc(User user, Pageable pageable);

    // Takes the row lock, so a cancel and an execution of the same order cannot both succeed
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") Long id);

    //get limit order for scheduler
    @EntityGraph(attributePaths = "coin")
    List<Order> findByStatusAndMode(OrderStatus status, OrderMode mode);

    // sort by status and user
    @EntityGraph(attributePaths = "coin")
    List<Order> findByUserAndStatusOrderByCreatedAtDesc(User user, OrderStatus status);

}
