package com.tenderpocket.models;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;

/**
 * One product asked for in a tender: its name, the quantity the tender asks for and the
 * model number offered for it. A tender has one row per product, in display order.
 */
@Entity
@Table(name = "tender_products", indexes = {
    @Index(name = "idx_tender_products_tender_order", columnList = "tender_id, display_order")
})
public class TenderProduct {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tender_id", nullable = false)
    private String tenderId;

    @Column(name = "product_name", nullable = false, length = 500)
    private String productName;

    @Column(name = "quantity")
    private Integer quantity;

    @Column(name = "model_number", length = 128)
    private String modelNumber;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Column(name = "updated_by")
    private String updatedBy;

    @Column(name = "updated_at")
    private String updatedAt;

    public TenderProduct() {}

    public TenderProduct(String tenderId, String productName, Integer quantity, String modelNumber, int displayOrder) {
        this.tenderId = tenderId;
        this.productName = productName;
        this.quantity = quantity;
        this.modelNumber = modelNumber;
        this.displayOrder = displayOrder;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    @JsonProperty("tenderId")
    public String getTenderId() { return tenderId; }
    public void setTenderId(String tenderId) { this.tenderId = tenderId; }

    @JsonProperty("name")
    public String getProductName() { return productName; }
    public void setProductName(String productName) { this.productName = productName; }

    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer quantity) { this.quantity = quantity; }

    @JsonProperty("modelNumber")
    public String getModelNumber() { return modelNumber; }
    public void setModelNumber(String modelNumber) { this.modelNumber = modelNumber; }

    @JsonProperty("displayOrder")
    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int displayOrder) { this.displayOrder = displayOrder; }

    @JsonProperty("updatedBy")
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }

    @JsonProperty("updatedAt")
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
