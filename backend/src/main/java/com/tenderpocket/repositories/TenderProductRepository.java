package com.tenderpocket.repositories;

import com.tenderpocket.models.TenderProduct;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TenderProductRepository extends JpaRepository<TenderProduct, Long> {
    List<TenderProduct> findByTenderIdOrderByDisplayOrderAscIdAsc(String tenderId);
    void deleteByTenderId(String tenderId);
}
