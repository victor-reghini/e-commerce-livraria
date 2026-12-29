# Especificação Arquitetural e de Engenharia de Software

Este documento consolida a arquitetura técnica, estrutura hexagonal de pastas, modelagem de dados, diagramas UML (Classes, Entidade-Relacionamento e Sequência), catálogo completo de endpoints REST e diretrizes de infraestrutura da **Plataforma de E-commerce, PDV e Gestão Multi-Tenant**.

Para a documentação web interativa e viva com renderização dinâmica e ferramentas de zoom/pan, acesse:
👉  (ou )

---

## 1. Visão Geral da Arquitetura & Diagramas UML

O sistema adota o padrão **Clean Architecture / Arquitetura Hexagonal (Ports & Adapters)** com **Java 25 LTS** e **Project Loom (Virtual Threads)** ativadas nativamente para altíssima concorrência I/O:

```
src/main/java/com/livraria/ecommerce/
├── domain/                    # Núcleo de regras de negócio puras (sem dependência de frameworks)
│   ├── model/                 # Entidades e Value Objects (Tenant, User, Product, Sku, etc.)
│   ├── port/in/               # Use Cases / Portas de Entrada (CatalogUseCase, BatchImportUseCase, etc.)
│   ├── port/out/              # Portas de Saída (Repositórios, Storage, Mensageria)
│   └── exception/             # Exceções de Domínio e Negócio
├── application/               # Serviços de Aplicação e Orquestração
│   ├── service/               # Implementação dos Use Cases (CatalogService, BatchImportService, etc.)
│   └── dto/                   # DTOs de comando e transferência
└── infrastructure/            # Adaptadores de Tecnologia e Frameworks
    ├── adapters/in/web/       # Controllers REST, Filtros (Tenant, MDC Logging), Exception Handlers e /docs
    ├── adapters/out/          # Implementações das Portas de Saída:
    │   ├── persistence/       # PostgreSQL com Row-Level Security (RLS) e HikariCP Tenant Aware
    │   └── storage/           # AWS SDK v2 (S3 nativo e MinIO local compatível com presigned URLs)
    ├── config/                # Configurações Spring (Segurança, OpenAPI, RabbitMQ, Redis, DataSource)
    └── security/              # Autenticação JWT, UserPrincipal e Filtros de Segurança
```

### 1.1. Diagrama de Arquitetura em 3 Camadas

```mermaid
flowchart TB
    subgraph Frontend["1. Camada Frontend (React 19 / Next.js)"]
        Loja["Loja Pública (Next.js SSR / App Router)"]
        PDV["PDV Mobile PWA (Barcode / Câmera ZXing)"]
        Admin["Painel Administrativo SPA (Gestão & Feiras)"]
    end

    subgraph Traefik["Proxy Reverso & SSL (Portátil VPS)"]
        Trf["Traefik v3 (Let's Encrypt / Auto-SSL)"]
    end

    subgraph Backend["2. Camada Backend (Java 25 LTS / Spring Boot 4.2.1)"]
        direction TB
        Filtros["Filtros HTTP (TenantFilter, MdcLoggingFilter, JwtFilter)"]
        API["REST Controllers (Inbound Adapters)"]
        UseCases["Inbound Ports & Application Services (Loom Threads)"]
        Domain["Domain Core (Entities, Enums, Validators, Fiscal Rateio)"]
        OutPorts["Outbound Ports (Repository, Storage, Messaging)"]
        Adapters["Outbound Adapters (JPA, Redis, RabbitMQ, S3)"]

        Filtros --> API --> UseCases --> Domain
        UseCases --> OutPorts --> Adapters
    end

    subgraph Storage["3. Armazenamento & Mensageria"]
        PG[("PostgreSQL 16 (RLS Ativado)")]
        RD[("Redis 7 (Tokens & Cache)")]
        RMQ[("RabbitMQ 3 (Filas Fiscais)")]
        S3[("MinIO S3 (Capas & E-books)")]
    end

    Frontend -->|HTTPS| Trf
    Trf -->|Reverse Proxy| Backend
    Adapters -->|SET LOCAL app.current_tenant| PG
    Adapters -->|Blacklist & Tokens| RD
    Adapters -->|Async Jobs| RMQ
    Adapters -->|Presigned URLs| S3
```

### 1.2. Diagrama de Classes de Domínio (UML Class Diagram)

O diagrama abaixo ilustra o núcleo de domínio, com separação de Produto Pai, Variações (SKUs), Composição de Kits Virtuais/Físicos e Validação de ISBN:

```mermaid
classDiagram
    class Tenant {
        +UUID id
        +String slug
        +String name
        +String cnpj
        +TenantStatus status
        +Map settings
    }

    class Company {
        +UUID id
        +UUID tenantId
        +String code
        +String name
        +TaxRegime taxRegime
        +boolean headquarters
        +Address address
    }

    class User {
        +UUID id
        +UUID tenantId
        +String email
        +String passwordHash
        +UserRole role
        +List~UUID~ allowedCompanyIds
        +boolean hasCompanyAccess(UUID companyId)
    }

    class Product {
        +UUID id
        +UUID tenantId
        +UUID categoryId
        +UUID publisherId
        +String title
        +String slug
        +ProductType productType
        +boolean active
        +List~ProductAuthor~ authors
        +List~Sku~ skus
        +addSku(Sku sku)
        +removeSku(UUID skuId)
        +addAuthor(UUID authorId, AuthorRole role)
        +getPrimarySku() Sku
    }

    class Sku {
        +UUID id
        +UUID tenantId
        +UUID productId
        +String skuCode
        +String barcode
        +String isbn
        +BindingType bindingType
        +int weightGrams
        +Dimensions dimensions
        +BigDecimal price
        +BigDecimal promotionalPrice
        +String ncm
        +String cfop
        +List~BundleItem~ bundleItems
        +EbookMetadata ebookMetadata
        +boolean isBundle()
        +boolean isEbook()
        +calculateVirtualStock(Map stockMap) int
        +decomposeBundleForFiscal(BigDecimal invoicedTotal) List~FiscalDecompositionItem~
    }

    class BundleItem {
        +UUID id
        +UUID bundleSkuId
        +UUID itemSkuId
        +int quantity
        +BundleType bundleType
        +BigDecimal discountPercentage
    }

    class Dimensions {
        +double height
        +double width
        +double depth
        +cubicVolume() double
    }

    class IsbnValidator {
        +clean(String isbn)$ String
        +isValid(String isbn)$ boolean
    }

    class FiscalDecompositionItem {
        +UUID skuId
        +String skuCode
        +int quantity
        +BigDecimal originalUnitPrice
        +BigDecimal proportionalUnitPrice
        +BigDecimal proportionalTotal
        +String ncm
        +String cfop
    }

    class StockTransfer {
        +UUID id
        +UUID tenantId
        +String transferNumber
        +UUID originCompanyId
        +UUID destinationCompanyId
        +TransferStatus status
        +TransferType transferType
        +List~StockTransferItem~ items
        +dispatch(UUID dispatchedBy)
        +receive(Map quantities, UUID receivedBy)
        +calculateTotalItems() int
        +calculateTotalValue() BigDecimal
    }

    class StockTransferItem {
        +UUID id
        +UUID skuId
        +String skuCode
        +int quantityRequested
        +int quantityDispatched
        +int quantityReceived
        +int getDivergence()
        +BigDecimal unitPrice
    }

    class StockMovement {
        +UUID id
        +UUID tenantId
        +UUID companyId
        +UUID skuId
        +MovementType movementType
        +int quantityChange
        +int balanceAfter
        +UUID referenceId
        +String reason
    }

    class BlindAudit {
        +UUID id
        +UUID tenantId
        +UUID companyId
        +String code
        +AuditStatus status
        +List~BlindAuditItem~ items
        +scanBarcode(UUID skuId, int count)
        +finalizeAudit()
        +reconcile()
        +getTotalDivergence() int
    }

    class BlindAuditItem {
        +UUID id
        +UUID skuId
        +int quantityScanned
        +int quantityExpected
        +int divergence
        +incrementScanned(int count)
    }

    class CashShift {
        +UUID id
        +UUID tenantId
        +UUID companyId
        +UUID cashierId
        +String shiftNumber
        +ShiftStatus status
        +BigDecimal openingBalance
        +BigDecimal expectedBalance
        +BigDecimal actualBalance
        +BigDecimal divergence
        +addSupply(BigDecimal amount, String reason)
        +addBleed(BigDecimal amount, String reason)
        +recordSalePayment(BigDecimal amount, PaymentMethod method)
        +closeBlind(BigDecimal countedCash, String notes)
    }

    class CashMovement {
        +UUID id
        +UUID shiftId
        +CashMovementType movementType
        +BigDecimal amount
        +PaymentMethod paymentMethod
        +String reason
    }

    class PosSale {
        +UUID id
        +UUID companyId
        +UUID shiftId
        +String saleNumber
        +UUID clientUuid
        +BigDecimal subtotal
        +BigDecimal discount
        +BigDecimal total
        +BigDecimal totalPaid
        +BigDecimal changeAmount
        +SaleStatus status
        +String nfceKey
        +NfceStatus nfceStatus
        +cancel()
    }

    class PosSaleItem {
        +UUID id
        +UUID skuId
        +int quantity
        +BigDecimal unitPrice
        +BigDecimal discount
        +BigDecimal subtotal
    }

    class PosSalePayment {
        +UUID id
        +PaymentMethod paymentMethod
        +BigDecimal amount
    }

    class Cart {
        +UUID id
        +UUID tenantId
        +String sessionId
        +UUID customerId
        +List~CartItem~ items
        +addItem(UUID skuId, int qty, BigDecimal price)
        +updateItemQuantity(UUID skuId, int qty)
        +removeItem(UUID skuId)
        +clear()
        +calculateSubtotal() BigDecimal
        +calculateTotalItems() int
    }

    class CartItem {
        +UUID id
        +UUID skuId
        +String skuCode
        +String productTitle
        +int quantity
        +BigDecimal unitPrice
        +getTotal() BigDecimal
    }

    class Order {
        +UUID id
        +UUID tenantId
        +String orderNumber
        +OrderStatus status
        +BigDecimal subtotal
        +BigDecimal discount
        +BigDecimal shippingAmount
        +BigDecimal totalAmount
        +ShippingCarrier shippingCarrier
        +ShippingService shippingService
        +String trackingCode
        +ShippingAddress shippingAddress
        +List~OrderItem~ items
        +List~OrderPayment~ payments
        +markAsPaid(String transactionId)
        +markAsInvoiced(LocalDate dueDate)
        +ship(String trackingCode, String trackingUrl)
        +deliver()
        +cancel(String reason)
    }

    class OrderItem {
        +UUID id
        +UUID skuId
        +String skuCode
        +String productTitle
        +int quantity
        +BigDecimal unitPrice
        +BigDecimal discount
        +BigDecimal total
    }

    class OrderPayment {
        +UUID id
        +EcommercePaymentMethod paymentMethod
        +PaymentGateway gateway
        +String gatewayTransactionId
        +PaymentStatus status
        +BigDecimal amount
        +int installments
        +String pixQrCode
        +String pixCopiaCola
        +String boletoBarcode
        +String boletoUrl
        +LocalDate boletoDueDate
        +markAsPaid(String transactionId)
    }

    class CorporateBudget {
        +UUID id
        +UUID tenantId
        +String budgetNumber
        +String corporateName
        +String cnpj
        +BudgetStatus status
        +BigDecimal totalAmount
        +int paymentTermsDays
        +LocalDate dueDate
        +submitForApproval()
        +approve(boolean hasOverdueInvoices)
        +reject(String reason)
        +markAsInvoiced(UUID orderId)
    }

    class CorporateBudgetItem {
        +UUID id
        +UUID skuId
        +String skuCode
        +String productTitle
        +int quantity
        +BigDecimal unitPrice
        +BigDecimal total
    }

    Tenant "1" --> "*" Company : possui filiais
    Tenant "1" --> "*" User : possui colaboradores
    Tenant "1" --> "*" Product : cataloga
    Tenant "1" --> "*" Cart : carrinhos
    Tenant "1" --> "*" Order : pedidos e-commerce
    Tenant "1" --> "*" CorporateBudget : orçamentos corporativos
    Cart "1" --> "*" CartItem : itens do carrinho
    Order "1" --> "*" OrderItem : itens faturados
    Order "1" --> "*" OrderPayment : parcelas e gateways
    CorporateBudget "1" --> "*" CorporateBudgetItem : itens orçados
    CorporateBudget ..> Order : faturado em
    Product "1" --> "*" Sku : variações
    Sku "1" --> "*" BundleItem : itens compostos
    Sku "1" --> "1" Dimensions : medidas frete
    Sku ..> FiscalDecompositionItem : decompõe em
    Sku ..> IsbnValidator : valida
    Company "1" --> "*" StockTransfer : remessas
    StockTransfer "1" --> "*" StockTransferItem : itens
    Company "1" --> "*" StockMovement : ledger
    Company "1" --> "*" BlindAudit : auditorias de retorno
    BlindAudit "1" --> "*" BlindAuditItem : contagens bipadas
    Company "1" --> "*" CashShift : turnos de caixa
    CashShift "1" --> "*" CashMovement : suprimentos / sangrias
    CashShift "1" --> "*" PosSale : vendas vinculadas
    PosSale "1" --> "*" PosSaleItem : itens vendidos
    PosSale "1" --> "*" PosSalePayment : múltiplos pagamentos
```

### 1.3. Diagrama Entidade-Relacionamento (ER) com Row-Level Security

Todas as tabelas de escopo do lojista possuem `tenant_id` e políticas ativas com `FORCE ROW LEVEL SECURITY`:

```mermaid
erDiagram
    tenants ||--o{ tenant_domains : "possui dominios"
    tenants ||--o{ companies : "possui filiais"
    tenants ||--o{ users : "possui usuarios"
    companies ||--o{ user_companies : "vincula"
    users ||--o{ user_companies : "pertence a"
    roles ||--o{ role_permissions : "contem permissoes"
    permissions ||--o{ role_permissions : "atribuidas a"

    tenants ||--o{ categories : "RLS protegido"
    tenants ||--o{ authors : "RLS protegido"
    tenants ||--o{ publishers : "RLS protegido"
    tenants ||--o{ products : "RLS protegido"
    categories ||--o{ products : "classifica"
    publishers ||--o{ products : "publica"
    products ||--o{ product_authors : "autoria"
    authors ||--o{ product_authors : "escreveu"

    products ||--o{ skus : "possui variacoes"
    skus ||--o{ bundle_items : "itens do kit"
    skus ||--o| ebook_metadata : "arquivo digital"
    skus ||--o{ product_images : "fotos"
    companies ||--o{ stock_items : "saldo fisico"
    skus ||--o{ stock_items : "estoque por filial"

    tenants {
        uuid id PK
        varchar slug UK
        varchar name
        varchar cnpj UK
        varchar status
        jsonb settings_json
    }

    companies {
        uuid id PK
        uuid tenant_id FK
        varchar code
        varchar name
        varchar tax_regime
        boolean is_headquarters
    }

    products {
        uuid id PK
        uuid tenant_id FK
        uuid category_id FK
        uuid publisherId FK
        varchar title
        varchar slug UK
        varchar product_type
        boolean active
    }

    skus {
        uuid id PK
        uuid tenant_id FK
        uuid product_id FK
        varchar sku_code UK
        varchar barcode
        varchar isbn
        varchar binding_type
        numeric price
        numeric cost_price
        varchar ncm
        varchar cfop
    }

    bundle_items {
        uuid id PK
        uuid tenant_id FK
        uuid bundle_sku_id FK
        uuid item_sku_id FK
        int quantity
        varchar bundle_type
    }

    stock_items {
        uuid id PK
        uuid tenant_id FK
        uuid company_id FK
        uuid sku_id FK
        int quantity
        int reserved_quantity
    }

    stock_transfers {
        uuid id PK
        uuid tenant_id FK
        varchar transfer_number UK
        uuid origin_company_id FK
        uuid destination_company_id FK
        varchar status
        varchar transfer_type
        timestamp dispatched_at
        timestamp received_at
    }

    stock_transfer_items {
        uuid id PK
        uuid tenant_id FK
        uuid transfer_id FK
        uuid sku_id FK
        int quantity_requested
        int quantity_dispatched
        int quantity_received
        numeric unit_cost
        numeric unit_price
    }

    stock_movements {
        uuid id PK
        uuid tenant_id FK
        uuid company_id FK
        uuid sku_id FK
        varchar movement_type
        int quantity_change
        int balance_after
        uuid reference_id
        timestamp created_at
    }

    blind_audits {
        uuid id PK
        uuid tenant_id FK
        uuid company_id FK
        uuid transfer_id FK
        varchar code UK
        varchar status
        uuid auditor_id
        timestamp completed_at
    }

    blind_audit_items {
        uuid id PK
        uuid tenant_id FK
        uuid audit_id FK
        uuid sku_id FK
        int quantity_scanned
        int quantity_expected
        int divergence
    }

    cash_shifts {
        uuid id PK
        uuid tenant_id FK
        uuid company_id FK
        uuid cashier_id FK
        varchar shift_number UK
        varchar status
        numeric opening_balance
        numeric expected_balance
        numeric actual_balance
        numeric divergence
        timestamp opened_at
        timestamp closed_at
    }

    cash_movements {
        uuid id PK
        uuid tenant_id FK
        uuid shift_id FK
        varchar movement_type
        numeric amount
        varchar payment_method
        varchar reason
        timestamp created_at
    }

    pos_sales {
        uuid id PK
        uuid tenant_id FK
        uuid company_id FK
        uuid shift_id FK
        varchar sale_number UK
        uuid client_uuid UK
        numeric subtotal
        numeric discount
        numeric total
        numeric total_paid
        numeric change_amount
        varchar status
        varchar nfce_key
        varchar nfce_status
        timestamp created_at
    }

    pos_sale_items {
        uuid id PK
        uuid tenant_id FK
        uuid sale_id FK
        uuid sku_id FK
        int quantity
        numeric unit_price
        numeric discount
        numeric subtotal
    }

    pos_sale_payments {
        uuid id PK
        uuid tenant_id FK
        uuid sale_id FK
        varchar payment_method
        numeric amount
    }

    tenants ||--o{ carts : "RLS protegido"
    carts ||--o{ cart_items : "contem"
    tenants ||--o{ orders : "RLS protegido"
    orders ||--o{ order_items : "contem"
    orders ||--o{ order_payments : "transacoes"
    tenants ||--o{ corporate_budgets : "RLS protegido"
    corporate_budgets ||--o{ corporate_budget_items : "itens orcamento"
    corporate_budgets ||--o| orders : "gera fatura a prazo"
    tenants ||--o{ processed_webhooks : "idempotencia estrita"

    carts {
        uuid id PK
        uuid tenant_id FK
        varchar session_id
        uuid customer_id FK
        timestamp created_at
    }

    cart_items {
        uuid id PK
        uuid tenant_id FK
        uuid cart_id FK
        uuid sku_id FK
        int quantity
        numeric unit_price
    }

    orders {
        uuid id PK
        uuid tenant_id FK
        varchar order_number UK
        varchar status
        numeric subtotal
        numeric discount
        numeric shipping_amount
        numeric total_amount
        varchar shipping_carrier
        varchar tracking_code
        timestamp paid_at
        timestamp shipped_at
        timestamp delivered_at
    }

    order_items {
        uuid id PK
        uuid tenant_id FK
        uuid order_id FK
        uuid sku_id FK
        varchar sku_code
        varchar product_title
        int quantity
        numeric unit_price
        numeric total
    }

    order_payments {
        uuid id PK
        uuid tenant_id FK
        uuid order_id FK
        varchar payment_method
        varchar gateway
        varchar gateway_transaction_id
        varchar status
        numeric amount
        text pix_copia_cola
        varchar boleto_barcode
        date boleto_due_date
    }

    corporate_budgets {
        uuid id PK
        uuid tenant_id FK
        varchar budget_number UK
        varchar corporate_name
        varchar cnpj
        varchar status
        numeric total_amount
        int payment_terms_days
        date due_date
        uuid invoiced_order_id FK
    }

    corporate_budget_items {
        uuid id PK
        uuid tenant_id FK
        uuid budget_id FK
        uuid sku_id FK
        int quantity
        numeric unit_price
        numeric total
    }

    processed_webhooks {
        uuid id PK
        uuid tenant_id FK
        varchar gateway
        varchar event_id UK
        varchar event_type
        varchar status
        timestamp processed_at
    }
```

### 1.4. Diagramas de Sequência dos Principais Fluxos

#### A. Multi-Tenancy RLS e Injeção de Sessão no HikariCP
```mermaid
sequenceDiagram
    autonumber
    actor Client as Cliente / React Frontend
    participant Filter as TenantFilter & MdcFilter
    participant Context as TenantContext (ThreadLocal)
    participant DataSource as TenantAwareDataSource
    participant DB as PostgreSQL 16 (RLS Kernel)

    Client->>Filter: Requisição HTTP (Header X-Tenant-ID / Subdomínio / JWT)
    Filter->>Context: setTenantId(uuid)
    Filter->>Filter: MDC.put("tenant_id", uuid)
    Filter->>DataSource: Executa consulta JPA / SQL
    DataSource->>DB: Obter conexão do HikariPool
    DataSource->>DB: SELECT set_config('app.current_tenant', :tenantId, false)
    DataSource->>DB: Executa SELECT / INSERT / UPDATE
    DB-->>DB: Filtra automaticamente via POLICY: USING (tenant_id = current_app_tenant())
    DB-->>DataSource: Retorna apenas registros pertencentes ao Tenant ativo
    DataSource-->>Client: Resposta isolada e segura
```

#### B. Estoque Virtual Dinâmico para Kits & Combos
```mermaid
sequenceDiagram
    autonumber
    actor Caixa as PDV Balcão / Loja Online
    participant ProdCtrl as ProductController
    participant CatalogService as CatalogService
    participant SkuRepo as SkuRepositoryPort
    participant StockRepo as StockRepositoryPort

    Caixa->>ProdCtrl: GET /api/v1/products/skus/{skuId}/stock?companyId={filialId}
    ProdCtrl->>CatalogService: calculateAvailableStock(tenantId, companyId, skuId)
    CatalogService->>SkuRepo: findById(skuId)
    SkuRepo-->>CatalogService: Sku (isBundle = true, BundleItems = [ItemA(qty=2), ItemB(qty=1)])
    CatalogService->>StockRepo: findAvailableStockBySkuIds(filialId, [ItemA, ItemB])
    StockRepo-->>CatalogService: Map {ItemA: 10 unid, ItemB: 4 unid}
    CatalogService->>CatalogService: sku.calculateVirtualStock(): min(10/2=5, 4/1=4) = 4
    CatalogService-->>ProdCtrl: Retorna saldo disponível = 4 kits
    ProdCtrl-->>Caixa: 200 OK: 4
```

#### C. Rateio e Decomposição Fiscal de Kits para NF-e/NFC-e
```mermaid
sequenceDiagram
    autonumber
    actor Fiscal as Motor de Faturamento (SEFAZ)
    participant Ctrl as ProductController
    participant Service as CatalogService
    participant Sku as Sku Domain Model

    Fiscal->>Ctrl: GET /api/v1/products/skus/{skuId}/fiscal-decomposition?invoicedTotal=180.00
    Ctrl->>Service: decomposeBundle(skuId, 180.00)
    Service->>Sku: decomposeBundleForFiscal(180.00)
    Note over Sku: Original A: R$ 89,90 | Original B: R$ 129,90<br/>Fator = 180,00 / (89,90 + 129,90)<br/>Pondera proporcional de centavos e reconcilia sobra na última linha
    Sku-->>Service: List de FiscalDecompositionItem:<br/>[Item A: R$ 73,62 (NCM 4901.99.00), Item B: R$ 106,38 (NCM 4901.99.00)]
    Service-->>Ctrl: Lista de itens decompostos
    Ctrl-->>Fiscal: 200 OK (Soma fecha perfeitamente em R$ 180,00)
```

#### D. Importação em Lote via Streaming com Rollback Isolado
```mermaid
sequenceDiagram
    autonumber
    actor Admin as Gestor da Livraria
    participant Ctrl as ProductController
    participant Batch as BatchImportService
    participant Parser as Apache POI / Commons CSV Streaming
    participant Tx as TransactionTemplate (Rollback Isolado)
    participant DB as Banco de Dados

    Admin->>Ctrl: POST /api/v1/products/import (Multipart File XLSX/CSV)
    Ctrl->>Batch: importSpreadsheet(tenantId, companyId, inputStream, fileName)
    Batch->>Parser: Inicia leitura em streaming linha a linha
    Parser-->>Batch: Agrupa em chunks de 500 registros
    loop Para cada linha do chunk
        Batch->>Tx: execute(status -> importaRegistro)
        alt Linha Válida
            Tx->>DB: Salva Categoria, Autor, Editora, Produto, SKU e Saldo
            Tx-->>Batch: Sucesso (successCount++)
        else Linha com Erro (ex: ISBN Inválido)
            Tx->>DB: Executa Rollback apenas desta linha
            Tx-->>Batch: Registra erro em List~BatchImportRowError~ (failureCount++)
        end
    end
    Batch-->>Ctrl: BatchImportResult {total: 1000, sucesso: 998, falhas: 2, errors: [...]}
    Ctrl-->>Admin: 200 OK + Relatório de Auditoria
```

#### E. Remessa de Estoque para Evento / Feira e Emissão de Romaneio
```mermaid
sequenceDiagram
    autonumber
    actor Gestor as Gestor de Operações
    participant Ctrl as EventStockController
    participant Service as EventStockService
    participant StockRepo as StockRepositoryPort
    participant MoveRepo as StockMovementRepositoryPort
    participant TransferRepo as StockTransferRepositoryPort

    Note over Gestor,TransferRepo: 1. Criação da Transferência e Reserva Temporária de Estoque
    Gestor->>Ctrl: POST /api/v1/transfers (Origem: Matriz, Destino: Feira Bienal, Itens: [SKU-1: 50 un])
    Ctrl->>Service: createTransfer(request, userId)
    Service->>StockRepo: getAvailableStock(Matriz, SKU-1)
    StockRepo-->>Service: Saldo disponível = 120 un (OK >= 50)
    Service->>StockRepo: reserveStock(Matriz, SKU-1, 50)
    Service->>MoveRepo: save(StockMovement: RESERVA, -50 un, ref: transferId)
    Service->>TransferRepo: save(Transfer: RESERVADO)
    TransferRepo-->>Ctrl: 201 Created (TRF-2026-001)

    Note over Gestor,TransferRepo: 2. Despacho e Saída Física de Estoque
    Gestor->>Ctrl: POST /api/v1/transfers/{id}/dispatch
    Ctrl->>Service: dispatchTransfer(transferId, userId)
    Service->>StockRepo: transferStock (Dedução física na Matriz)
    Service->>MoveRepo: save(StockMovement: TRANSFERENCIA_SAIDA, -50 un)
    Service->>TransferRepo: save(Transfer: EM_TRANSITO)
    TransferRepo-->>Ctrl: 200 OK (Status: EM_TRANSITO)

    Note over Gestor,TransferRepo: 3. Geração do Romaneio de Transporte
    Gestor->>Ctrl: GET /api/v1/transfers/{id}/romaneio
    Ctrl->>Service: generateRomaneio(transferId)
    Service-->>Ctrl: RomaneioDocumentResponse (Peso Cúbico: 25.000g, R$ 2.450,00, Dados Fiscais)
    Ctrl-->>Gestor: 200 OK (Documento gerado para transporte)
```

#### F. Conferência Cega de Retorno com Bipagem e Conciliação no Ledger
```mermaid
sequenceDiagram
    autonumber
    actor Operador as Operador de Conferência (Logística)
    participant Ctrl as EventStockController
    participant Service as EventStockService
    participant SkuRepo as SpringDataSkuRepository
    participant AuditRepo as BlindAuditRepositoryPort
    participant StockRepo as StockRepositoryPort
    participant MoveRepo as StockMovementRepositoryPort

    Note over Operador,MoveRepo: 1. Abertura da Conferência Cega vinculada à Remessa
    Operador->>Ctrl: POST /api/v1/audits (companyId: Feira, transferId: TRF-001)
    Ctrl->>Service: createBlindAudit(request)
    Service->>AuditRepo: save(BlindAudit: ABERTA, esperado = menor entre recebido e saldo da unidade)
    AuditRepo-->>Ctrl: 201 Created (AUD-100)

    Note over Operador,MoveRepo: 2. Bipagem Rápida de Códigos de Barras / ISBNs
    loop Para cada exemplar físico desembalado
        Operador->>Ctrl: POST /api/v1/audits/{id}/scan (barcode: "9788535902778", qty: 1)
        Ctrl->>Service: scanBarcode(auditId, barcode, 1)
        Service->>SkuRepo: findByBarcode / findByIsbn / findBySkuCode
        SkuRepo-->>Service: Sku encontrado (ID, Título, SKU)
        Service->>AuditRepo: audit.scanBarcode(skuId, 1) -> incrementa quantityScanned & recalcula divergência
    end

    Note over Operador,MoveRepo: 3. Finalização e Conciliação Contábil / Ledger
    Operador->>Ctrl: POST /api/v1/audits/{id}/finalize
    Ctrl->>Service: finalizeAudit(auditId)
    Operador->>Ctrl: POST /api/v1/audits/{id}/reconcile
    Ctrl->>Service: reconcileAudit(auditId, userId)
    Service->>StockRepo: Ajusta saldo físico real por SKU (ex: +3 ou -2)
    Service->>MoveRepo: save(StockMovement: AJUSTE_AUDITORIA com divergência e saldo após)
    Service->>AuditRepo: save(BlindAudit: CONCILIADA)
    AuditRepo-->>Ctrl: 200 OK (Auditoria concluída com divergências conciliadas)
```

#### G. Turno de Caixa, Suprimento, Sangria e Fechamento Cego
```mermaid
sequenceDiagram
    autonumber
    actor Caixa as Operador de Caixa / Balcão
    participant Ctrl as PosController
    participant Service as PosService
    participant ShiftRepo as CashShiftRepositoryPort

    Note over Caixa,ShiftRepo: 1. Abertura do Turno com Fundo de Troco
    Caixa->>Ctrl: POST /api/v1/pos/shifts/open (openingBalance: R$ 100,00)
    Ctrl->>Service: openShift(companyId, 100.00, cashierId)
    Service->>ShiftRepo: save(CashShift: ABERTO, openingBalance: R$ 100,00)
    ShiftRepo-->>Ctrl: 201 Created (CX-2026-001)

    Note over Caixa,ShiftRepo: 2. Suprimento e Sangria com Trava de Saldo em Gaveta
    Caixa->>Ctrl: POST /api/v1/pos/shifts/{id}/supply (amount: R$ 50,00)
    Ctrl->>Service: supplyCash(shiftId, 50.00, "Reforço troco")
    Service->>ShiftRepo: Registra movimento SUPRIMENTO (Saldo gaveta = R$ 150,00)
    Caixa->>Ctrl: POST /api/v1/pos/shifts/{id}/bleed (amount: R$ 100,00)
    Ctrl->>Service: bleedCash(shiftId, 100.00, "Retirada cofre")
    Service->>ShiftRepo: Valida saldo >= 100 e registra SANGRIA (Saldo gaveta = R$ 50,00)

    Note over Caixa,ShiftRepo: 3. Fechamento Cego com Apuração de Quebra de Caixa
    Caixa->>Ctrl: POST /api/v1/pos/shifts/{id}/close (countedCash: R$ 48,00)
    Ctrl->>Service: closeShift(shiftId, 48.00)
    Note over Service: Esperado = R$ 50,00 | Contado = R$ 48,00 | Divergência = R$ -2,00
    Service->>ShiftRepo: save(CashShift: FECHADO, divergence: -2.00)
    ShiftRepo-->>Ctrl: 200 OK (Turno fechado com auditoria)
```

#### H. Venda Balcão / Feira, Múltiplos Pagamentos, Baixa de Estoque e NFC-e
```mermaid
sequenceDiagram
    autonumber
    actor Cliente as Consumidor Presencial
    actor Caixa as Operador PDV
    participant Ctrl as PosController
    participant Service as PosService
    participant StockRepo as StockRepositoryPort
    participant MoveRepo as StockMovementRepositoryPort
    participant SaleRepo as PosSaleRepositoryPort
    participant ShiftRepo as CashShiftRepositoryPort

    Cliente->>Caixa: Apresenta 2 Livros (EAN-13: 9788576082675, R$ 50,00 cada)
    Caixa->>Ctrl: POST /api/v1/pos/sales (Itens: [SKU-1: 2 un], Pagamentos: [PIX: R$ 60,00, Dinheiro: R$ 50,00])
    Ctrl->>Service: createSale(request, cashierId)
    Service->>StockRepo: getAvailableStock(Filial, SKU-1)
    StockRepo-->>Service: Saldo disponível = 15 un (OK >= 2)
    Note over Service: Total: R$ 100,00 | Pago: R$ 110,00 | Troco: R$ 10,00
    Service->>StockRepo: setStockQuantity (Baixa física de 2 un na filial)
    Service->>MoveRepo: save(StockMovement: VENDA_PDV, -2 un, ref: saleId)
    Service->>ShiftRepo: Registra no turno PIX R$ 60,00 e Dinheiro R$ 40,00 (sem o troco)
    Note over Service: Gera Chave de 44 dígitos (Modelo 65), XML e QR Code SEFAZ
    Service->>SaleRepo: save(PosSale: CONCLUIDA, nfceStatus: EMITIDA)
    SaleRepo-->>Ctrl: 201 Created (VD-500)
    Ctrl-->>Caixa: 201 Created (Retorna dados da venda e troco de R$ 10,00)
    Caixa->>Ctrl: GET /api/v1/pos/sales/{id}/receipt
    Ctrl-->>Caixa: Retorna cupom térmico ESC/POS
```

#### I. PDV Offline & Ingestão Resiliente com Chave de Idempotência
```mermaid
sequenceDiagram
    autonumber
    actor PDV as PWA PDV Mobile (Offline-First)
    participant Ctrl as PosController
    participant Service as PosService
    participant SaleRepo as PosSaleRepositoryPort
    participant StockRepo as StockRepositoryPort

    Note over PDV,StockRepo: 1. Sincronização Delta de Catálogo
    PDV->>Ctrl: GET /api/v1/pos/sync/catalog?companyId={standId}&updatedSince={timestamp}
    Ctrl->>Service: syncCatalog(standId, timestamp)
    Service-->>Ctrl: OfflineCatalogSyncResponse (Itens compactos com código, barcode, preço e estoque)
    Ctrl-->>PDV: 200 OK (Cache local no IndexedDB)

    Note over PDV,StockRepo: 2. Vendas Offline e Ingestão com Idempotência
    PDV->>PDV: Realiza vendas offline gerando UUID v4 único (client_uuid) por venda
    PDV->>Ctrl: POST /api/v1/pos/sync/offline-sales (Lote de vendas)
    Ctrl->>Service: syncOfflineSales(salesList)
    loop Para cada venda recebida
        Service->>SaleRepo: findByClientUuid(tenantId, clientUuid)
        alt Já Processada (Retransmissão de Rede)
            SaleRepo-->>Service: Venda já existente (Ignora sem duplicar estoque nem faturamento)
        else Nova Venda
            Service->>StockRepo: Baixa estoque físico
            Service->>SaleRepo: Salva venda e gera NFC-e em contingência offline
        end
    end
    Service-->>Ctrl: OfflineBatchSyncResult (Sucesso com contagem de deduplicações)
    Ctrl-->>PDV: 200 OK
```

#### J. Checkout Transparente e Webhooks Assíncronos Pagar.me V5 (Idempotência e Mensageria)
```mermaid
sequenceDiagram
    autonumber
    actor Cliente as Cliente Loja Virtual
    participant Ctrl as EcommerceController
    participant Service as EcommerceService
    participant Gateway as PagarmeGatewayAdapter (API V5)
    participant DB as PostgreSQL (RLS)
    participant HookCtrl as PaymentWebhookController
    participant Queue as RabbitMQ (queue.nfe.emission)
    participant Nfe as NfeEmissionListener

    Note over Cliente,DB: 1. Checkout Transparente e Reserva de Estoque
    Cliente->>Ctrl: POST /api/v1/ecommerce/checkout (Itens, Frete, Pagamento PIX/Cartão)
    Ctrl->>Service: checkout(tenantId, request)
    Service->>DB: Valida estoque e reserva unidades temporariamente
    Service->>Gateway: Cria pedido/cobrança no Pagar.me v5
    Gateway-->>Service: Retorna QR Code PIX, Linha Digitável ou Token Aprovado
    Service->>DB: Salva Order (AGUARDANDO_PAGAMENTO) e OrderPayment
    Service-->>Ctrl: OrderResponse {orderNumber, pixQrCode, copiaCola}
    Ctrl-->>Cliente: 201 Created (Exibe QR Code na tela)

    Note over HookCtrl,Queue: 2. Webhook Assíncrono de Pagamento e Idempotência
    Gateway->>HookCtrl: POST /api/v1/webhooks/pagarme {type: "order.paid", id: "hook_123"}
    HookCtrl->>HookCtrl: Confere a prova do segredo da loja (HMAC ou Basic Auth), senão 401
    HookCtrl->>Service: processPagarmeWebhook(tenantId, eventId, payload)
    Service->>DB: Consulta processed_webhooks (hook_123)
    alt Webhook Já Processado Anteriormente
        Service-->>HookCtrl: Ignora com idempotência (200 OK)
    else Primeiro Recebimento do Webhook
        Service->>DB: Trava o pedido pelo id da transação e confere o valor em centavos
        Service->>DB: Atualiza Order para PAGO e debita estoque real (VENDA_ECOMMERCE)
        Service->>DB: Registra evento na tabela processed_webhooks
        Service-->>HookCtrl: 200 OK (Sucesso)
        Service->>Queue: Após o commit, publica {tenantId, orderId}
        Queue->>Nfe: Entrega a mensagem (3 tentativas, depois queue.nfe.emission.dlq)
        Nfe->>DB: Trava o pedido e emite a NF-e, se ele ainda não tiver nota
    end
```

**Decisões do webhook (26/12/2026):**
- **Autenticação (`PagarmeWebhookAuthenticator`):** usa o `settings.pagarme.webhookSecret` da loja. A documentação pública da V5 manda "validar assinatura do webhook", mas não define cabeçalho nem algoritmo; por isso são aceitos `X-Hub-Signature: sha256=…|sha1=…` (HMAC do corpo) **ou** Basic Auth com o segredo como senha. Loja sem segredo recusa tudo (401). Quando o formato real for confirmado no painel do Pagar.me, remova o que não for usado.
- **Quem é pago:** só `order.paid`/`charge.paid`, localizando o pedido pelo id do gateway (nunca pelo número do pedido) e conferindo o valor. Valor divergente gera `ERROR` no log e não altera o pedido.
- **Concorrência:** `order.paid` e `charge.paid` chegam quase juntos com ids diferentes; a leitura com `PESSIMISTIC_WRITE` garante uma única baixa de estoque.
- **Loja:** o Pagar.me não envia `X-Tenant-ID`; vale o domínio da URL ou a loja padrão, e o controller define o `TenantContext` para o RLS.
- **Pendências:** o `SefazGatewayAdapter` é simulado (as notas não têm valor fiscal); provedores comparados e lista do que muda em `deploy/docs/NOTA-FISCAL.md`. O `PagarmeGatewayAdapter` cobra de verdade quando a loja tem chave; sem chave, simula enquanto `APP_PAYMENTS_SIMULATED=true` (§5.4.3).

**Decisões da emissão automática de NF-e (26/12/2026):**
- **Quando:** todo pedido que passa a pago gera a mensagem: cartão aprovado no checkout, webhook e confirmação manual no Admin.
- **Fluxo:** `PaymentEventPublisherPort` → exchange `ecommerce.direct`, chave `nfe.emission` → `queue.nfe.emission` → `NfeEmissionListener` → `FiscalUseCase.emitNfeForPaidOrder`. A publicação ocorre **depois do commit**, para o consumidor enxergar o pedido pago e um rollback não gerar nota.
- **Uma nota por pedido:** a emissão trava o pedido, então a automática e a manual não se duplicam. Pedido cancelado, ou que já tem nota (mesmo rejeitada ou cancelada), não é emitido automaticamente.
- **Falhas:** 3 tentativas e depois `queue.nfe.emission.dlq`. Sem RabbitMQ o pagamento é confirmado do mesmo jeito, mas a mensagem se perde: o log registra o pedido e a nota precisa ser emitida no Admin. Uma tabela de *outbox* eliminaria essa perda (pendente).

#### K. Venda a Prazo / Orçamento Institucional e Trava de Inadimplência Obrigatória
```mermaid
sequenceDiagram
    autonumber
    actor ClientePJ as Cliente Institucional (Escola/Universidade)
    actor Gestor as Gestor Comercial da Livraria
    participant Ctrl as CorporateBudgetController
    participant Service as CorporateBudgetService
    participant OrderRepo as OrderRepositoryPort (RLS)
    participant DB as PostgreSQL (RLS)

    Note over ClientePJ,DB: 1. Solicitação e Criação do Orçamento
    ClientePJ->>Ctrl: POST /api/v1/budgets (CNPJ, Itens, Prazo: 30 dias)
    Ctrl->>Service: createBudget(tenantId, request)
    Service->>DB: Salva CorporateBudget (Status: RASCUNHO)
    Ctrl-->>ClientePJ: 201 Created (ORC-20261112-001)

    Note over Gestor,OrderRepo: 2. Avaliação de Crédito & Trava de Inadimplência
    Gestor->>Ctrl: POST /api/v1/budgets/{id}/approve
    Ctrl->>Service: approveBudget(tenantId, budgetId)
    Service->>OrderRepo: hasOverdueInvoices(tenantId, budget.cnpj)
    alt Cliente Inadimplente (Possui boletos/pedidos faturados vencidos)
        OrderRepo-->>Service: Retorna TRUE
        Service-->>Ctrl: Lança BusinessException ("Trava de Inadimplência ativada")
        Ctrl-->>Gestor: 422 Unprocessable Entity (Bloqueio Automático)
    else Cliente Adimplente (Sem pendências financeiras)
        OrderRepo-->>Service: Retorna FALSE
        Service->>DB: Atualiza status para APROVADO e calcula data de vencimento
        Service-->>Ctrl: Retorna Orçamento Aprovado
        Ctrl-->>Gestor: 200 OK
    end

    Note over Gestor,DB: 3. Faturamento e Baixa de Estoque
    Gestor->>Ctrl: POST /api/v1/budgets/{id}/invoice
    Ctrl->>Service: invoiceBudget(tenantId, budgetId)
    Service->>DB: Converte em Pedido (FATURADO_A_PRAZO), debita estoque e emite fatura de 30 dias
    Service->>DB: Marca Orçamento como FATURADO com link para o pedido
    Ctrl-->>Gestor: 200 OK (Faturamento concluído e liberado para expedição)
```

#### L. Homologação Fiscal SEFAZ: Emissão de NF-e 55, Chave de Acesso Módulo 11 e Contingência Offline
```mermaid
sequenceDiagram
    autonumber
    actor Admin as Administrador / Sistema
    participant FiscalCtrl as FiscalController
    participant FiscalSvc as FiscalService
    participant KeyGen as SefazAccessKeyGenerator
    participant XmlBld as NfeXmlBuilder
    participant Sefaz as SefazGatewayAdapter
    participant DB as PostgreSQL 16 (RLS Kernel)
    participant Audit as AuditService (LGPD Masked)
    participant Metrics as ObservabilityMetricsService

    Note over Admin,Metrics: 1. Disparo de Emissão de NF-e Modelo 55 (E-commerce)
    Admin->>FiscalCtrl: POST /api/v1/fiscal/invoices/nfe/order/{orderId}
    FiscalCtrl->>FiscalSvc: emitNfeForOrder(orderId, series)
    FiscalSvc->>DB: Busca Pedido e Filial Emitente (RLS)
    FiscalSvc->>DB: getNextInvoiceNumber (Sequencial Atômico por Filial/Série)
    FiscalSvc->>KeyGen: generateKey(cUF=35, AAMM=2611, CNPJ, mod=55, nNF, cDV)
    KeyGen-->>FiscalSvc: Retorna Chave Canônica de 44 Dígitos (com Módulo 11)
    FiscalSvc->>XmlBld: buildNfeXml (Imunidade Livros Art. 150 CF/88, CSOSN 400, CST 08)
    XmlBld-->>FiscalSvc: Retorna XML Canônico Assinado com DigestValue

    Note over FiscalSvc,Sefaz: 2. Transmissão e Homologação SEFAZ
    FiscalSvc->>Sefaz: authorizeInvoice(xml, accessKey, "55", "SP")
    alt SEFAZ Operacional (Status 100 - Autorizado)
        Sefaz-->>FiscalSvc: SefazAuthResult.success(protocolNumber: 135260001234567, nfeProc)
        FiscalSvc->>DB: Salva fiscal_invoices (Status: AUTORIZADA, XML com protocolo)
    else SEFAZ Offline / Timeout (Fallback Automático de Contingência)
        Sefaz-->>FiscalSvc: SefazAuthResult.contingency(accessKey, "Indisponibilidade SEFAZ")
        FiscalSvc->>DB: Salva fiscal_invoices (Status: CONTINGENCIA, tpEmis=9)
    end

    Note over FiscalSvc,Metrics: 3. Auditoria Imutável e Telemetria
    FiscalSvc->>Audit: recordEvent("FISCAL_NFE_EMITTED", key, details)
    Audit->>DB: Insere em audit_logs (RLS Protegido)
    FiscalSvc->>Metrics: recordInvoiceEmitted("55", status)
    FiscalSvc-->>FiscalCtrl: Retorna FiscalInvoiceResponse
    FiscalCtrl-->>Admin: 201 Created (Chave, Protocolo, Status)
```

#### M. Observabilidade Distribuída, Trilha de Auditoria Imutável (LGPD/PCI-DSS) e Métricas Prometheus
```mermaid
sequenceDiagram
    autonumber
    actor Cliente as Usuário / Sistema Externo
    participant MdcFilter as MdcLoggingFilter
    participant Controller as REST Controllers
    participant AuditSvc as AuditService
    participant DB as PostgreSQL 16 (RLS)
    participant Prom as Prometheus Scraper (/actuator/prometheus)
    participant Loki as Grafana Loki / CloudWatch (Logs JSON)

    Note over Cliente,Loki: 1. Injeção de Contexto Distribuído (MDC & Correlation-ID)
    Cliente->>MdcFilter: Requisição HTTP (Header X-Correlation-ID, X-Tenant-ID)
    MdcFilter->>MdcFilter: MDC.put("correlation_id", uuid), MDC.put("tenant_id", tenantId)
    MdcFilter->>Controller: Encaminha Requisição com Contexto
    Controller->>Loki: Log estruturado em JSON contendo tenant_id, correlation_id, user_id

    Note over Controller,DB: 2. Trilha de Auditoria Imutável com Mascaramento LGPD/PCI-DSS
    Controller->>AuditSvc: recordEvent(userId, action, details)
    AuditSvc->>AuditSvc: Mascara CPF (***.456.789-**), PAN (4111********1111) e Tokens
    AuditSvc->>DB: INSERT INTO audit_logs (Imutável via Rules: no_update, no_delete)

    Note over Prom,Controller: 3. Coleta de Métricas de Negócio em Tempo Real
    Prom->>Controller: GET /actuator/prometheus
    Controller-->>Prom: Exporta contadores (ecommerce.orders, fiscal.invoices, JVM, Threads)
```

---

### Isolamento Multi-Tenant com PostgreSQL RLS (Row-Level Security)
Diferente de abordagens frágeis onde o isolamento depende exclusivamente de cláusulas `WHERE tenant_id = ?` no código da aplicação, a plataforma utiliza **Row-Level Security (RLS) nativo no PostgreSQL**:
1. O filtro HTTP intercepta a requisição e extrai o `tenant_id` (via cabeçalho `X-Tenant-ID`, subdomínio ou token JWT).
2. O `TenantAwareDataSource` injeta o contexto na conexão do pool HikariCP: `SELECT set_config('app.current_tenant', :tenantId, false)`.
3. O PostgreSQL bloqueia nativamente em nível de engine qualquer tentativa de leitura ou escrita fora do tenant ativo através da política com `FORCE ROW LEVEL SECURITY`.

---

## 2. Stack de Infraestrutura & Observabilidade (Fase 1: VPS)

Projetado sob o princípio do **Twelve-Factor App** e **Zero Cloud-Lock-In**, permitindo execução idêntica em máquina local, em VPS Linux com Docker Compose, ou em serviços gerenciados AWS (ECS/RDS/ElastiCache/S3) apenas alterando variáveis de ambiente.

| Serviço | Tecnologia | Papel no Ecossistema |
| :--- | :--- | :--- |
| **Roteamento & SSL** | Traefik v3 | Descoberta automática de containers e emissão de SSL Let's Encrypt |
| **Banco de Dados** | PostgreSQL 16 Alpine | Banco relacional com RLS e extensões `uuid-ossp` e `pgcrypto` |
| **Cache & Sessões** | Redis 7.2 Alpine | Cache de alta velocidade, sessões e rate limiting |
| **Armazenamento S3** | MinIO Server | S3-compatible local com buckets pré-configurados (`ecommerce-media`, `ecommerce-ebooks`) |
| **Mensageria** | RabbitMQ 3.13 Management | Processamento assíncrono de NF-e, webhooks e notificações |
| **Métricas** | Prometheus + Micrometer | Coleta de métricas da JVM, Virtual Threads e latências de checkout |
| **Logs Estruturados** | Grafana Loki + Promtail | Ingestão e agregação de logs JSON em streaming com labels de MDC |
| **Visualização & Alertas** | Grafana 11.2 | Dashboards visuais em tempo real, painel de logs e consulta LogQL |

### 2.1. Arquitetura de Monitoramento de Logs & Métricas

```
┌────────────────────────────────────────────────────────┐
│             Backend Spring Boot 4.2.1                  │
│                                                        │
│  MdcLoggingFilter (tenant_id, correlation_id, user_id) │
│                          │                             │
│                          ▼                             │
│       LogstashEncoder (Logback Console JSON)           │
└──────────────────────────┬─────────────────────────────┘
                           │ stdout (Docker logging driver)
                           ▼
┌────────────────────────────────────────────────────────┐
│            Promtail Container (Daemon Log Collector)   │
│   Lê /var/run/docker.sock e anota metadados de tags    │
└──────────────────────────┬─────────────────────────────┘
                           │ HTTP POST /loki/api/v1/push
                           ▼
┌────────────────────────────────────────────────────────┐
│                   Grafana Loki                         │
│       Indexação de streams por labels e chunks TSDB    │
└──────────────────────────┬─────────────────────────────┘
                           │
                           ▼
┌────────────────────────────────────────────────────────┐
│                 Grafana Dashboard (Port 3000)          │
│   Dashboards pré-provisionados com LogQL e Prometheus  │
└────────────────────────────────────────────────────────┘
```

#### Consultas LogQL de Referência (Loki)
- **Logs por Tenant isolado:** `{container="ecommerce-backend"} | json | tenant_id="00000000-0000-0000-0000-000000000001"`
- **Rastreabilidade por Correlation ID:** `{container="ecommerce-backend"} | json | correlation_id="<uuid>"`
- **Filtro de Exceções:** `{container="ecommerce-backend"} | json | level="ERROR"`
- **Erros de Transmissão SEFAZ:** `{container="ecommerce-backend"} |= "SEFAZ" |= "ERROR"`

---

## 3. Catálogo de Endpoints REST & Especificação de Serviços

### 3.1. Catálogo Completo de Endpoints REST

| Método | Endpoint | Permissão RBAC | Descrição |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/health` | Pública | Health check com verificação de Virtual Threads |
| `GET` | `/docs` ou `/documentation` | Pública | Portal HTML interativo de documentação e diagramas UML |
| `GET` | `/api/v1/auth/tenant-info` | Pública | Resolução visual do Tenant para a tela de login |
| `POST` | `/api/v1/auth/login` | Pública | Autenticação por credenciais com emissão de Access e Refresh Token |
| `POST` | `/api/v1/auth/refresh` | Pública | Rotação de Refresh Token com invalidação anterior no Redis |
| `POST` | `/api/v1/auth/logout` | Autenticado | Inclusão do token na blacklist do Redis e revogação de sessão |
| `POST` | `/api/v1/tenants` | `SUPER_ADMIN` | Cadastro de novo Tenant |
| `GET` | `/api/v1/tenants/{id}` | `SUPER_ADMIN` | Buscar Tenant por ID |
| `GET` | `/api/v1/tenants/slug/{slug}` | `SUPER_ADMIN` | Buscar Tenant por slug |
| `POST` | `/api/v1/companies` | `TENANT_ADMIN` | Cadastrar filial ou stand de feira/evento |
| `GET` | `/api/v1/companies/{id}` | `STOCK_READ` | Buscar filial por ID |
| `GET` | `/api/v1/companies/code/{code}` | Autenticado | Buscar filial pelo código mnemônico (ex: MATRIZ) |
| `GET` | `/api/v1/companies` | `STOCK_READ` | Listar todas as filiais do Tenant |
| `POST` | `/api/v1/users` | `USER_MANAGE` | Criar novo usuário com atribuição de cargo e lojas permitidas |
| `GET` | `/api/v1/users/me` | Autenticado | Consultar perfil, filiais e permissões do usuário logado |
| `GET` | `/api/v1/users/{id}` | `USER_MANAGE` | Buscar colaborador por ID |
| `PUT` | `/api/v1/users/{id}` | `USER_MANAGE` | Atualizar dados do colaborador |
| `PUT` | `/api/v1/users/{id}/password` | `USER_MANAGE` | Redefinição de senha com hash BCrypt |
| `PATCH` | `/api/v1/users/{id}/status` | `USER_MANAGE` | Bloquear ou desbloquear colaborador |
| `POST` | `/api/v1/taxonomy/categories` | `CATALOG_WRITE` | Criar categoria de produto |
| `GET` | `/api/v1/taxonomy/categories` | Pública | Listar categorias do Tenant |
| `POST` | `/api/v1/taxonomy/authors` | `CATALOG_WRITE` | Cadastrar autor |
| `GET` | `/api/v1/taxonomy/authors` | Pública | Listar todos os autores |
| `POST` | `/api/v1/taxonomy/publishers` | `CATALOG_WRITE` | Cadastrar editora |
| `GET` | `/api/v1/taxonomy/publishers` | Pública | Listar todas as editoras |
| `POST` | `/api/v1/products` | `CATALOG_WRITE` | Criar Produto Pai com SKUs iniciais opcionais |
| `PUT` | `/api/v1/products/{id}` | `CATALOG_WRITE` | Atualizar metadados gerais do Produto Pai |
| `PATCH` | `/api/v1/products/{id}/status?active=` | `CATALOG_WRITE` | Colocar ou tirar o produto de venda na loja (num kit, a variação acompanha) |
| `GET` | `/api/v1/products/{id}` | Pública | Buscar produto completo por ID com variações e autores |
| `GET` | `/api/v1/products/slug/{slug}` | Pública | Buscar produto pelo slug amigável (Loja Pública / SEO) |
| `GET` | `/api/v1/products` | Pública | Pesquisar catálogo com filtros facetados e paginação |
| `DELETE` | `/api/v1/products/{id}` | `CATALOG_WRITE` | Remover produto e todas as suas variações associadas |
| `POST` | `/api/v1/products/{id}/skus` | `CATALOG_WRITE` | Adicionar SKU/Variação ao produto com dados de frete e fiscais |
| `PUT` | `/api/v1/products/skus/{skuId}` | `CATALOG_WRITE` | Atualizar variação (SKU) |
| `PATCH` | `/api/v1/products/skus/{skuId}/status?active=` | `CATALOG_WRITE` | Colocar ou tirar a variação de venda (loja e PDV) |
| `GET` | `/api/v1/products/skus/{skuId}` | Pública | Buscar SKU por ID |
| `GET` | `/api/v1/products/skus/barcode/{barcode}` | Pública | Busca rápida de SKU por código de barras (EAN-13) para PDV |
| `GET` | `/api/v1/products/skus/isbn/{isbn}` | Pública | Busca de SKU por ISBN com validação de formato |
| `DELETE` | `/api/v1/products/skus/{skuId}` | `CATALOG_WRITE` | Remover variação |
| `GET` | `/api/v1/products/skus/{skuId}/stock` | `STOCK_READ` | Saldo disponível por filial (calcula dinamicamente para Kits) |
| `GET` | `/api/v1/products/skus/{skuId}/fiscal-decomposition` | `STOCK_READ` | Decomposição e rateio proporcional de combo para NF-e/NFC-e |
| `POST` | `/api/v1/products/{id}/upload-cover-url` | `CATALOG_WRITE` | Gerar URL pré-assinada do S3 para upload direto de capa |
| `POST` | `/api/v1/products/skus/{skuId}/upload-ebook-url` | `CATALOG_WRITE` | Gerar URL pré-assinada do S3 para upload de arquivo digital |
| `GET` | `/api/v1/products/skus/{skuId}/download-ebook-url` | Autenticado + compra paga (ou `CATALOG_WRITE`) | Gerar link temporário de download do e-book |
| `POST` | `/api/v1/products/import` | `CATALOG_WRITE` | Upload e importação em streaming de XLSX/CSV com rollback isolado |
| `POST` | `/api/v1/transfers` | `STOCK_WRITE` | Criar transferência/remessa de estoque para evento ou filial com reserva |
| `GET` | `/api/v1/transfers` | `STOCK_READ` | Listar transferências de estoque (com filtro opcional por filial) |
| `GET` | `/api/v1/transfers/{id}` | `STOCK_READ` | Obter detalhes de uma transferência de estoque por ID |
| `POST` | `/api/v1/transfers/{id}/dispatch` | `STOCK_WRITE` | Despachar transferência de estoque (coloca em trânsito) |
| `POST` | `/api/v1/transfers/{id}/receive` | `STOCK_WRITE` | Confirmar recebimento com detecção automática de divergência |
| `GET` | `/api/v1/transfers/{id}/romaneio` | `STOCK_READ` | Gerar Romaneio formal de transporte e carga com pesos cúbicos e fiscais |
| `POST` | `/api/v1/audits` | `STOCK_WRITE` | Criar conferência cega (bipagem pós-feira ou auditoria física) |
| `GET` | `/api/v1/audits` | `STOCK_READ` | Listar conferências cegas de uma empresa/stand (`companyId`) |
| `GET` | `/api/v1/audits/{id}` | `STOCK_READ` | Obter detalhes da conferência cega, itens bipados e divergências |
| `POST` | `/api/v1/audits/{id}/scan` | `STOCK_WRITE` | Bipar código de barras (EAN-13, ISBN ou SKU) incrementando contagem |
| `POST` | `/api/v1/audits/{id}/finalize` | `STOCK_WRITE` | Finalizar contagem da conferência cega e fechar período de bipagem |
| `POST` | `/api/v1/audits/{id}/reconcile` | `STOCK_WRITE` | Conciliar saldos físicos com base nas divergências da conferência no ledger |
| `GET` | `/api/v1/stock/movements` | `STOCK_READ` | Consultar histórico contábil e imutável de movimentações de estoque (ledger) |
| todos | `/api/v1/budgets/**` | `FINANCIAL_VIEW` | Orçamentos corporativos |
| `GET` | `/api/v1/budgets/search` | `FINANCIAL_VIEW` | Histórico de orçamentos paginado, com período e totais (§5.4.12) |
| `GET` | `/api/v1/sales-history` | equipe; cada tipo de venda segue a sua permissão | Histórico de todas as vendas, paginado, com período e totais (§5.4.12) |
| `GET` | `/api/v1/fiscal/invoices/search` | `FISCAL_EMIT_NFE` ou `FISCAL_EMIT_NFCE` | Histórico de notas paginado, com período e totais |
| `GET` | `/api/v1/fiscal/pending-orders` | `FISCAL_EMIT_NFE` ou `FISCAL_EMIT_NFCE` | Pedidos sem nota ativa, paginados |
| `GET` | `/api/v1/fiscal/**` | `FISCAL_EMIT_NFE` ou `FISCAL_EMIT_NFCE` | Consulta de notas, XML, DANFE e status da SEFAZ |
| `POST` | `/api/v1/fiscal/invoices/{id}/cancel` | `TENANT_ADMIN` | Cancelar nota fiscal |
| `GET` | `/api/v1/observability/summary` | `FINANCIAL_VIEW` | Resumo de métricas do negócio |
| `GET` | `/api/v1/events/{companyId}/dashboard` | `STOCK_READ` | Dashboard em tempo real do evento/feira: despachados, faturamento e alertas |

### 3.2. Exemplos de Requisições via cURL

#### 1. Verificar integridade do backend
```bash
curl -X GET http://localhost:8080/api/v1/health
```

#### 2. Autenticar usuário default (Tenant Matriz)
```bash
curl -X POST http://localhost:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{
    "tenantId": "00000000-0000-0000-0000-000000000001",
    "email": "admin@livrariamatriz.com.br",
    "password": "Admin@123456"
  }'
```

#### 3. Cadastrar um Livro Pai com SKU e ISBN
```bash
curl -X POST http://localhost:8080/api/v1/products \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer <SEU_JWT_TOKEN>" \
  -H "X-Tenant-ID: 00000000-0000-0000-0000-000000000001" \
  -d '{
    "tenantId": "00000000-0000-0000-0000-000000000001",
    "title": "Clean Code",
    "slug": "clean-code",
    "synopsis": "Um guia para o desenvolvimento de software ágil.",
    "productType": "BOOK",
    "initialSkus": [
      {
        "tenantId": "00000000-0000-0000-0000-000000000001",
        "skuCode": "LIV-CLEAN-CODE",
        "barcode": "9788576082675",
        "isbn": "978-85-7608-267-5",
        "bindingType": "BROCHURA",
        "weightGrams": 650,
        "height": 23.0,
        "width": 16.0,
        "depth": 2.5,
        "price": 89.90,
        "ncm": "4901.99.00",
        "cfop": "5102"
      }
    ]
  }'
```

#### 4. Consultar Rateio Fiscal de um Kit de Livros
```bash
curl -X GET "http://localhost:8080/api/v1/products/skus/<SKU_KIT_ID>/fiscal-decomposition?invoicedTotal=150.00" \
  -H "Authorization: Bearer <TOKEN>"
```

#### 5. Importar Planilha de Estoque em Lote (Streaming XLSX/CSV)
```bash
curl -X POST "http://localhost:8080/api/v1/products/import" \
  -H "Authorization: Bearer <SEU_JWT_TOKEN>" \
  -H "X-Tenant-ID: 00000000-0000-0000-0000-000000000001" \
  -F "file=@planilha_livros.csv"
```

---

## 4. Deploy em Produção (VPS Linux - Hostinger KVM2: 8GB RAM, 2 vCPUs)

Com o **Frontend desacoplado e hospedado no Netlify**, 100% dos recursos da VPS ficam dedicados à infraestrutura de backend, dados e mensageria. A orquestração [docker-compose.vps.yml](docker-compose.vps.yml) foi calibrada especificamente para uma máquina de **8 GB de RAM e 2 vCPUs**:

### Orçamento de Memória e vCPU (8 GB RAM / 2 vCPUs)

| Container / Serviço | Limite Memória | Reserva (Base) | Limite CPU | Otimizações Específicas Aplicadas |
| :--- | :--- | :--- | :--- | :--- |
| **Backend (Java 25 / Spring Boot 4)** | `1792 MB` | `1024 MB` | `1.8 vCPU` | G1GC (`MaxGCPauseMillis=100`), String Deduplication, Virtual Threads, Heap: `-Xms768m -Xmx1344m`, HikariCP: `max=10, min=4` |
| **PostgreSQL 16 (Alpine)** | `1536 MB` | `512 MB` | `1.5 vCPU` | `shared_buffers=384MB`, `effective_cache_size=1280MB`, `work_mem=8MB`, `random_page_cost=1.1` (NVMe), `max_conn=60` |
| **Redis 7.2 (Alpine)** | `384 MB` | `128 MB` | `0.5 vCPU` | `--maxmemory 256mb`, política `allkeys-lru`, AOF persistente |
| **RabbitMQ 3.13 (Alpine)** | `512 MB` | `256 MB` | `0.75 vCPU` | `RABBITMQ_VM_MEMORY_HIGH_WATERMARK=0.6`, thread pooling Erlang otimizado |
| **MinIO (S3 Local)** | `512 MB` | `256 MB` | `0.75 vCPU` | `GOMAXPROCS=1`, upload/download de mídia e e-books |
| **Traefik v3.1 (Proxy + SSL)** | `192 MB` | `64 MB` | `0.5 vCPU` | Let's Encrypt automático, compressão gzip/zstd, roteamento SSL |
| **Prometheus v2.54** | `384 MB` | `192 MB` | `0.5 vCPU` | Scrape a cada 30s (redução de 66% de overhead de CPU), retenção de 7 dias / 4GB |
| **Grafana Loki 3.2** | `384 MB` | `192 MB` | `0.5 vCPU` | Compactador e retenção ativa de 7 dias (168h), TSDB filesystem |
| **Grafana Promtail 3.2** | `128 MB` | `64 MB` | `0.25 vCPU` | Scrape de Docker socket com intervalo de 15s |
| **Grafana 11.2** | `256 MB` | `128 MB` | `0.5 vCPU` | Dashboard persistente, visualização rápida |
| **Buffer Livre (OS / Linux Cache)** | **~2.1 GB** | — | — | Headroom reservado para Kernel, Docker daemon e Linux Page Cache do NVMe |

### Comandos de Inicialização na VPS

```bash
# 1. Configurar variáveis no servidor
cp .env.example .env
nano .env  # Configurar DOMAIN_NAME, TRAEFIK_ACME_EMAIL e senhas seguras

# 2. Inicializar os serviços com Traefik, SSL Let's Encrypt e limites de recursos
docker compose -f docker-compose.vps.yml up -d
```

### Otimizações do Sistema Operacional Ubuntu (Host KVM2)
Execute uma única vez no servidor Ubuntu para garantir estabilidade e evitar OOM killer:
```bash
# Criar swapfile de 4GB no NVMe como rede de segurança
sudo fallocate -l 4G /swapfile && sudo chmod 600 /swapfile
sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab

# Ajustar parâmetros de kernel recomendados para banco e containers
sudo sysctl -w vm.swappiness=10
sudo sysctl -w vm.max_map_count=262144
sudo sysctl -w fs.file-max=2097152
```

### Rotina de Backup Automatizado do Banco
O repositório inclui o script [backup-postgres.sh](file:///home/npd/Downloads/projects/e-commerce-livraria/scripts/backup-postgres.sh) com `pg_dump` compactado e rotação automática de 7 dias:
```bash
# Adicione ao crontab do servidor para executar diariamente às 03:00 da manhã
0 3 * * * /opt/ecommerce-backend/scripts/backup-postgres.sh >> /var/log/pg_backup.log 2>&1
```

---

## 5. Transição Transparente para Nuvem AWS (Fase 2)

O backend possui desacoplamento total de provedor de nuvem via variáveis de ambiente:
- **Armazenamento:** Para migrar do MinIO para Amazon S3 nativo, remova a variável `AWS_ENDPOINT_URL` e preencha as credenciais AWS IAM. O código Java utiliza `software.amazon.awssdk:s3` sem qualquer alteração.
- **Banco de Dados:** Aponte `SPRING_DATASOURCE_URL` para o endpoint do Amazon RDS PostgreSQL Multi-AZ.
- **Cache:** Aponte `SPRING_DATA_REDIS_HOST` para o Amazon ElastiCache Redis.

---

---

## 5. Operação, Segurança e Resiliência em Produção (Fase 2: Kubernetes)

### 5.1. Tratamento uniforme de erros HTTP
`GlobalExceptionHandler` converte erros do **cliente** em 4xx (parâmetro/cabeçalho ausente e tipo inválido → 400, método não permitido → 405 com `Allow`,
mídia não suportada → 415, JSON ilegível → 400, recurso inexistente → 404, limite excedido → **429 + `Retry-After`**). Apenas falhas inesperadas viram 500 genérico
(sem vazar detalhes; o `correlationId` liga a resposta ao log). Testes: `GlobalExceptionHandlerTest`.

### 5.2. Persistência de usuário e vínculo com filiais
`UserPersistenceAdapter.save` usa `saveAndFlush`: o vínculo em `user_companies` é gravado por `JdbcTemplate` (SQL imediato) enquanto o INSERT do JPA só ocorreria no commit;
sem o flush a FK `user_companies_user_id_fkey` falhava (500 ao criar usuário com `companyIds`). Coberto no smoke de CI contra Postgres real.

### 5.3. Autenticação: limite de tentativas e contas temporárias
```mermaid
sequenceDiagram
  participant C as Cliente
  participant A as AuthService
  participant L as LoginAttemptLimiter (Redis)
  participant U as UserRepository
  C->>A: login(tenant, e-mail, senha)
  A->>L: assertAllowed -> 429 se >= 5 falhas em 15 min
  A->>U: findByEmailAndTenantId
  A->>A: usuário ativo? senha confere? (falha => recordFailure)
  A->>U: isExpired(userId)  (users.expires_at < now())
  A->>L: reset (sucesso)
  A-->>C: tokens JWT (acesso + refresh)
```
- **Limitador:** chave `auth:login-fail:<tenant>:<e-mail>` com TTL = janela; independe do IP. Se o Redis cair, falha **aberta** (não bloqueia login legítimo) e registra erro.
- **Conta temporária:** `users.expires_at` (migration V11). `TemporaryUserExpirationService` define `expires_at = agora + N dias` **uma única vez** no 1º boot
  (`APP_SECURITY_BOOTSTRAP_ADMIN_EXPIRY_DAYS`, 0 = desligado) e uma rotina diária (03:30) inutiliza contas vencidas: `active=false`, senha inválida (`!expired`),
  nome/e-mail anonimizados e vínculos com filiais removidos. **Não apaga a linha**: `audit_logs` é imutável (regra bloqueia UPDATE/DELETE) e `cash_shifts.cashier_id` é `RESTRICT`.
  `authenticate` e `refreshToken` recusam contas vencidas mesmo com a senha correta.

### 5.4. Pedidos do cliente ("Meus Pedidos")
`EcommerceController` resolve o `UserPrincipal` e, para o papel `CUSTOMER`, restringe listagem (`listOrdersByCustomer`), leitura e cancelamento aos pedidos cujo `customerId` é o do usuário
(404 para pedido alheio, sem revelar existência). Operações da equipe (`ship`, `deliver`, `boleto`, `confirm-payment`) exigem `!hasAuthority('ROLE_CUSTOMER')`.

Com `GET /orders?mine=true` a listagem traz só as compras de quem está logado, também para a equipe (tela "Meus Pedidos" da loja; a gestão usa a rota sem o parâmetro).

**Dono do carrinho e do pedido (26/12/2026):** carrinho, frete e checkout são rotas públicas, então a identidade vem **sempre do token**, nunca da requisição (`EcommerceController.loggedShopperId`). O antigo `customerId` (query/corpo) é ignorado.
- Sem token, ou com login de outra loja: compra de visitante, com o carrinho da sessão. A busca por sessão só devolve carrinhos **sem** cliente.
- Token enviado mas inválido/vencido: **401**, para o frontend renovar o login. Tratar como visitante deixaria a compra fora de "Meus Pedidos".
- Quem entra com a compra em andamento leva os itens de visitante se o carrinho da conta estiver vazio; se já houver itens, os dois não são misturados.
- O frontend iguala o carrinho do servidor ao da tela antes de cotar frete e cobrar (define quantidades, não soma).

**O valor cobrado é o valor mostrado:**
- O servidor é a fonte do preço. `EcommerceService.getOrCreateCart` atualiza os itens com o preço atual a cada leitura; a regra da promoção é única (`Sku.effectivePrice`, usada por loja, checkout e PDV).
- Só é vendido o que está à venda: produto **e** variação ativos (`SpringDataSkuRepository.findSellableIds`). Adicionar, cotar e finalizar recusam com 400, citando os títulos; ler e remover continuam funcionando para o cliente resolver. Num kit vale a situação do próprio kit, não a dos componentes.
- O checkout refaz a cotação. Transportadora/serviço que não existe mais responde 400, sem troca automática.
- O frontend envia em `expectedTotal` o total que está na tela. Se preço, promoção ou frete mudaram, a API responde 400 antes de chamar o gateway e o cliente confirma o novo valor.
- `Tenant.freeShippingThreshold()` é a fonte única do frete grátis: `shipping.freeShippingThreshold`, depois `freeShippingThreshold` e, sem configuração, R$ 150 (0 desliga).

**Itens e pagamentos do pedido:** `Order`, `CorporateBudget` e as demais raízes com `orphanRemoval` devem ser salvas com os filhos **dentro da coleção** da entidade. Salvar o pai com a coleção vazia e os filhos à parte
faz o Hibernate apagar os filhos existentes: até 26/12/2026 confirmar, enviar ou cancelar um pedido (ou avançar um orçamento) apagava itens e pagamentos, e a NF-e do PIX saía sem itens. Coberto por `OrderAndBudgetPersistenceTest` e `smoke-pagamento.sh`.

### 5.4.1. Isolamento entre lojas e permissões (26/12/2026)
```mermaid
flowchart TD
  R[Requisição] --> T[TenantFilter: loja pelo X-Tenant-ID ou domínio]
  T --> J{Tem login válido?<br/>só token ACCESS}
  J -- não --> P[Rota pública: exige a loja, senão 400]
  J -- sim --> S{Loja pedida = loja do login?}
  S -- não, e não é SUPER_ADMIN --> N[403]
  S -- sim, ou SUPER_ADMIN --> A[Permissão da rota: PreAuthorize]
  A --> D[Consultas filtradas pela loja + RLS no PostgreSQL]
```
- **O login vale só para a própria loja.** `JwtAuthenticationFilter` compara a loja pedida com a do token. O RLS sozinho não basta: ele filtra pela loja do contexto, que vinha do cabeçalho enviado por quem chama.
- **Sem loja, 400.** Os controllers usam `TenantContext.resolve`; não existe mais loja padrão nem `tenantId` aceito no corpo. Exceção: o webhook do Pagar.me, que não envia o cabeçalho e é autenticado pelo segredo da loja.
- **Toda rota declara sua permissão.** `ApiPermissionsTest` falha se surgir rota sem `@PreAuthorize` fora da lista de exceções (públicas ou com verificação de dono no método).
- **Dados internos fora das respostas públicas:** `costPrice` e produtos inativos só para quem tem `CATALOG_WRITE`.
- **E-book:** o download exige login e compra paga do SKU, avulso ou em kit (`EcommerceUseCase.hasPurchased`), ou `CATALOG_WRITE`. Pedido cancelado perde o acesso.
- **`SUPER_ADMIN`** acessa todas as lojas, então só outro `SUPER_ADMIN` cria, promove ou altera um.

### 5.4.2. Sessões e filiais (26/12/2026)
```mermaid
flowchart TD
  K[Token ACCESS com assinatura válida] --> Q[UserSessionStore.findActive: 1 consulta]
  Q --> C{Conta ativa e no prazo?<br/>versão da sessão igual?<br/>sessão não encerrada?}
  C -- não --> V[Segue sem login: rota pública funciona,<br/>rota protegida responde 403]
  C -- sim --> U[Papel, permissões e filiais ATUAIS do banco]
  U --> F{BranchAccess: a filial é permitida?}
  F -- não --> N[403]
  F -- sim --> O[Operação]
```
- **O token identifica, o banco autoriza.** Papel e permissões continuam no token por compatibilidade, mas a API não os usa. Custa uma consulta por chave primária a cada requisição autenticada; sem cache, porque ele atrasaria o bloqueio.
- **Dois níveis de encerramento:** `sid` (uma sessão, no "Sair": tabela `revoked_sessions`) e `ver` (todas, ao bloquear ou trocar a senha: `users.session_version`). Ficam no PostgreSQL, e não no Redis, para que uma queda ou limpeza do cache não devolva o acesso.
- **Refresh token:** um por sessão no Redis (`auth:refresh:<usuário>:<sid>`), só para impedir a reutilização de um token já trocado. Se o Redis cair, a renovação continua e o encerramento segue valendo.
- **Tokens anteriores à V12** não têm `sid`/`ver`: valem como versão 0 e ganham `sid` na primeira renovação. "Sair" com um deles encerra todas as sessões do usuário.
- **`BranchAccess`** é a regra única de filiais, chamada nos serviços de PDV, estoque, eventos e notas. `TENANT_ADMIN`, `SUPER_ADMIN`, usuários sem filial marcada e processos internos não têm restrição.
  - Transferência: envia e despacha quem opera a origem; recebe quem opera o destino; consulta quem opera uma das duas.
  - Evento: exige acesso à unidade do evento; retirar estoque exige acesso à origem. O gerente limitado que cria um evento é vinculado a ele.
  - **Fora da regra, de propósito:** pedidos da loja virtual e orçamentos (são da loja, não de uma filial) e a lista de filiais (necessária para escolher o destino de uma transferência).

### 5.4.3. Pagamento e aviso de NF-e (28/12/2026)
**Aviso de NF-e (tabela `nfe_outbox`, V15).** O aviso é gravado na mesma transação que marca o pedido como pago. O `NfeOutboxRelay` roda a cada 2 s, reserva as linhas com `FOR UPDATE SKIP LOCKED` (várias réplicas podem rodar juntas), publica fora da transação e só marca como publicado depois que o RabbitMQ confirma que uma fila recebeu. Falhou, tenta de novo em 15 s, 30 s, 1 min, 2 min e depois a cada 5 min, sem desistir. Os publicados são apagados após 7 dias (`app.nfe-outbox.retention-days`). O mesmo aviso pode chegar duas vezes: o consumidor trava o pedido e não emite se já houver nota.

**Pagamento.** O checkout tem três passos:
1. Uma transação grava o pedido, reserva o estoque e esvazia o carrinho.
2. A cobrança no Pagar.me acontece sem transação aberta.
3. Outra transação grava o resultado: pago, recusado (pedido cancelado, estoque liberado, carrinho devolvido) ou pendente.

- Chave de idempotência: o id do pagamento. Código no Pagar.me: número do pedido mais 8 caracteres do id do pagamento.
- `gateway_transaction_id` guarda o pedido do Pagar.me (`or_...`); a coluna nova `gateway_charge_id` (V16) guarda a cobrança (`ch_...`), usada no estorno.
- Sem resposta: a API procura o pedido pelo código antes de repetir. Se não der para saber, o pedido fica aguardando e o `PaymentReconciliationJob` confere a cada minuto. Se em 5 minutos a cobrança não existir, o pedido é cancelado. O cartão nunca é cobrado de novo por essa rotina.
- Cartão: token do navegador, depois cartão do cliente no Pagar.me, depois pedido com `card_id`. Segundo a documentação, é o caminho que serve para contas PSP e Gateway.
- **Transação durante a chamada HTTP:** resolvido no checkout, no cancelamento e no boleto da equipe. No faturamento de orçamento a chamada ainda ocorre dentro da transação, no último passo e com prazo de 15 s por chamada. É ação da equipe, de baixo volume; separar exigiria reescrever o fluxo.

### 5.4.4. Venda a prazo, tipos de pedido e doações (28/12/2026)
- Migrations: `V17` (filial, endereço e liberação da trava no orçamento), `V18` (`orders.order_type`, tipo da venda e link do comprador), `V19` (`skus.distribution` e `donation_requests`, com RLS e FORCE). Só acrescentam colunas anuláveis ou com valor padrão e uma tabela nova, para a versão anterior continuar funcionando durante a troca.
- Trava: `OrderRepositoryPort.findOpenTermInvoices` compara o documento só com números. O faturamento trava o cliente (`pg_advisory_xact_lock`), então dois faturamentos ao mesmo tempo não passam juntos.
- Pedido sem `order_type` é classificado pela forma de pagamento (`Order.getOrderType`).
- Link do comprador: `/orcamento?loja=<id>#<token>`. São 32 bytes aleatórios e o banco guarda só o SHA-256. O token fica depois do `#` e é enviado no corpo, então não aparece em logs de endereço. Rotas públicas: `POST /api/v1/store/budgets/{view,approve,reject}`.
- E-mail: `EmailSenderPort` (`SmtpEmailSender`) e `BudgetMailService`, fora das transações. Falha de e-mail não desfaz a venda.
- Doações: `DonationService` e `/api/v1/donations`. O pedido é criado por `EcommerceUseCase.createDonationOrder`. O frete é calculado no servidor na solicitação e esse valor é o cobrado.
- `skus.distribution`: `VENDA` (ou nulo), `DOACAO`, `DOWNLOAD_GRATUITO`. Os dois últimos não entram no carrinho nem no checkout.
- `ApiPermissionsTest`: as três rotas públicas do comprador foram acrescentadas à lista de exceções.

### 5.4.5. Promoções com período (28/12/2026)
A regra "qual preço vale agora" fica só em `domain/model/catalog/Promotion.java` (preço, início, fim; dias inteiros no horário de Brasília, último dia incluído). `Sku` e `SkuJpaEntity` perguntam a ela a cada leitura. Não há rotina agendada nem cache de catálogo no Redis (ele guarda frete, limites de login e sessões), então não há o que invalidar quando uma promoção começa ou termina.

Nas respostas da API, `promotionalPrice` é sempre o preço em vigor hoje; promoções agendadas só aparecem em `/promotions` e na sincronização do PDV. No navegador, a regra equivalente para o caixa sem internet está em `src/lib/utils/promotion.ts`: se mudar uma, mude a outra.

Leitura de planilhas: `SpreadsheetReader` (extraído da importação do Catálogo, que passou a usá-lo).

### 5.4.6. Conferência diária dos eventos (28/12/2026)
- Tabela `fair_event_day_closings` (V14, RLS com FORCE): uma linha por fechamento, com os valores e itens em JSONB. Um gatilho só permite preencher os campos de reabertura, uma única vez. O índice único parcial garante um fechamento ativo por evento e dia; os reabertos ficam como histórico.
- "Dia" é o dia de `pos_sales.created_at` em `America/Sao_Paulo`.
- Concorrência: a venda trava a linha de `fair_events` com `FOR SHARE`; fechar, reabrir e finalizar usam `FOR UPDATE`. O fechamento espera as vendas em andamento e as seguintes já encontram o dia fechado. A tela envia uma `revision` dos valores que mostrou; se algo mudou, o fechamento é recusado e a tela recarrega sem apagar o que foi contado.
- Saldo esperado = saldo atual menos os movimentos posteriores ao dia. Edição ou cancelamento posterior conta no dia da venda. Kit não tem saldo próprio: contam-se os livros dele.
- O troco sai do dinheiro (`NetPayments`, usado também no fechamento final).
- API: `GET /api/v1/fair-events/{id}/days`, `GET .../days/{data}`, `POST .../days/{data}/close`, `POST .../days/{data}/reopen`.
- Auditoria: `EVENT_DAY_CLOSED` e `EVENT_DAY_REOPENED`.

### 5.4.7. Valor esperado do turno de caixa (28/12/2026)
- Esperado em dinheiro = fundo de abertura + suprimentos + vendas − sangrias − estornos. O fundo fica só em `cash_shifts.opening_balance`; antes também virava um suprimento e contava duas vezes.
- `VENDA` grava o que ficou na loja, sem o troco (`PosSale.netPayments`), igual à conferência dos eventos.
- Cancelar uma venda grava `ESTORNO` em cada forma de pagamento: no turno da venda ou, se ele já fechou, no turno aberto de quem cancela. Sem turno aberto, o cancelamento é aceito e a auditoria (`POS_SALE_CANCELLED`, campo `refundShift`) registra que a devolução foi fora do caixa. Turno fechado nunca muda.
- Editar uma venda na gestão do evento grava só a diferença, e só se o turno dela ainda estiver aberto.
- Concorrência: cada operação reserva a linha do turno (`FOR NO KEY UPDATE`, que não conflita com a chave estrangeira das vendas); cancelar e editar reservam antes a venda. Ordem das travas: venda, evento, turno, estoque. `cash_movements` só recebe linhas novas; antes, cada gravação apagava e regravava todas.
- A API só devolve `expectedBalance` depois do fechamento, porque a contagem é às cegas. Quem valida a sangria é o backend.

### 5.4.8. Estoque em operações simultâneas (28/12/2026)
- Problema: cada fluxo lia o saldo, calculava e gravava. Duas vendas ao mesmo tempo liam o mesmo valor e uma das baixas se perdia.
- Regra: antes de conferir ou alterar o estoque, reserve de uma vez todas as linhas da operação com `StockRepositoryPort.lockStock` (ou `SpringDataStockItemRepository.lockForUpdate`). A reserva (`SELECT … FOR UPDATE`) vale até o fim da transação e relê o saldo.
- As linhas são reservadas sempre na ordem filial, SKU. Assim, duas vendas com os mesmos livros em ordem trocada não travam uma à outra. **Todo fluxo novo que mexe em estoque precisa seguir essa regra.**
- Ordem das travas: venda, evento, turno, estoque. Pedido, transferência, conferência cega e extravio também são reservados antes do estoque; por isso o segundo clique em despachar, conciliar ou estornar é recusado. Toda alteração em `FairEventService` reserva o evento antes de ler o status: `lockEditableEvent` (`FOR SHARE`, não segura as vendas) ou, para gravar a linha do evento, `lockEditableEventForUpdate` (`FOR UPDATE`).
- `syncOfflineSales` abre uma transação por venda. Com o lote inteiro em uma só, dois aparelhos podiam travar um ao outro.
- `StockItemJpaEntity` usa `@DynamicUpdate`: a importação de planilha, que grava um saldo absoluto, não desfaz uma reserva feita ao mesmo tempo. O saldo da planilha continua valendo sobre vendas feitas durante a importação.

### 5.4.9. Conferência cega (28/12/2026)
- **Sem transferência:** o esperado de cada livro é o saldo do sistema na primeira bipagem dele. Livro não bipado fica fora da conferência e o saldo não muda, para uma contagem parcial não zerar o resto da loja.
- **Com transferência:** confere só a caixa. O esperado é o menor valor entre o recebido e o saldo atual da unidade; livro da lista não bipado conta como falta e livro fora da lista, como sobra. Só abre na unidade de destino e depois do recebimento.
- A conciliação aplica a diferença sobre o saldo do momento, não o valor contado. Assim, vendas feitas entre a contagem e a conciliação continuam descontadas. Limite: um livro vendido enquanto os exemplares dele ainda estão sendo bipados pode sair como falta.
- Bipar, finalizar e conciliar reservam a conferência (`BlindAuditRepositoryPort.lock`).

### 5.4.10. Totais de eventos sem limite de vendas (28/12/2026)
- Toda consulta paginada precisa de uma ordem única (termine com o id), senão itens empatados se repetem ou somem entre páginas.
- Total nunca sai de uma lista paginada. Para somar, use consulta agregada (`PosSaleRepositoryPort.sumByCompanyId`, `StockMovementRepositoryPort.soldBySku`); para saber se existe, `existsNotCancelledWithSku`.
- O detalhe do evento precisa de todas as vendas, porque o frontend pagina no navegador. `findAllByCompanyId(tenantId, companyId)` busca itens, pagamentos e títulos em blocos de 1.000 vendas, em vez de várias consultas por venda.
- Se os eventos passarem de 10.000 vendas, o próximo passo é paginar as vendas na API e devolver só os totais no detalhe.

### 5.4.11. Livro desativado ou sem saldo no PDV (28/12/2026)
- **Regra:** desativado não é vendido em lugar nenhum. No PDV ele aparece na busca, com aviso, para o atendente saber que o livro existe. Item sem saldo também aparece só na busca.
- Um item está ativo quando o livro **e** a variação estão ativos. `syncCatalog` envia todos, com `active` e `physicalStock`; o desativado vai com `availableStock` zero, e por isso um caixa desatualizado também não vende.
- `PosService.createSale` recusa item desativado. Exceção: `syncOfflineSales`, porque a venda já aconteceu e recusá-la a prenderia na fila do aparelho.
- Editar uma venda existente do evento não faz essa checagem: é correção do gerente.
- No PDV, bipar ou teclar Enter prefere o item com saldo, depois o ativo sem saldo e só então o desativado. O mesmo ISBN pode estar em um cadastro antigo.

### 5.4.12. Históricos paginados no servidor (28/12/2026)
- **Regra:** tela de histórico não busca "os últimos N" para filtrar no navegador. O servidor filtra, conta e soma; a tela mostra uma página.
- Parâmetros: `page` a partir de 0, `size` padrão 20 e máximo 200, `from` e `to` em `AAAA-MM-DD`. Os dias são os de Brasília e o último está incluído. Sem datas, vale todo o histórico. Período invertido responde 400.
- Os totais (`totals` ou `summary`) são de todo o período e ignoram os outros filtros; `totalItems` conta só o que passou nos filtros.
- `SalesHistoryPersistenceAdapter` junta pedidos, orçamentos e vendas do PDV com `UNION ALL` e calcula canal, envio e pagamento em SQL. Essa regra existe só ali: ao criar um status, atualize o `CASE`. Orçamento faturado aparece junto do pedido, não em outra linha.
- A consulta usa SQL direto. Por isso filtra `tenant_id` explicitamente, além do RLS, e recebe as filiais de `BranchAccess.restrictedCompanyIds()`.
- Busca por texto passa por `LikePattern`: `%` e `_` valem como texto, e CPF ou CNPJ é procurado com ou sem pontuação.
- **Limite:** os totais percorrem todas as vendas do período. Com 116 mil vendas, a página leva 0,85 s (0,41 s com um mês selecionado). Se passar de 1 s em produção, comece por um período padrão na tela.
- **Nota cancelada:** nunca é alterada. Uma nova emissão cria outra nota, e as buscas por pedido ou venda devolvem a mais recente.

### 5.4.13. Consultas em bloco no catálogo (28/12/2026)
- **Regra:** ao montar uma lista, busque cada tabela uma vez, com `IN`, e distribua em memória. Nunca consulte dentro do laço dos produtos. `ProductPersistenceAdapterTest` falha se a quantidade de consultas crescer com a de livros.
- `ProductPersistenceAdapter` e `SkuPersistenceAdapter` têm um único caminho para um ou vários registros. O saldo da lista vem de `CatalogUseCase.calculateAvailableStock(..., Collection<Sku>)`, que já soma os componentes dos kits.
- **Sem cache, de propósito:** preço, promoção, saldo e desativação aparecem na hora. Se a vitrine voltar a pesar, o próximo passo é paginar na tela ou guardar a resposta por alguns segundos.

### 5.4.14. Número de pedido e de orçamento (28/12/2026)
- Formato `PREFIXO-AAAAMMDD-NNNNN`, com sequência por loja, prefixo (`PED`, `PED-FAT`, `PED-DOA`, `ORC`) e dia de Brasília. `OrderNumberPort` é o único lugar que gera número; o último usado fica em `order_numbering` (migration `V20`, com RLS).
- **Sem buracos:** o número faz parte da transação do pedido. Se ela é desfeita, ele volta a ficar livre.
- **Custo:** dois pedidos da mesma loja e do mesmo prefixo não são gravados ao mesmo tempo; um espera o outro confirmar. Uma instância local de 2 núcleos fez cerca de 45 compras por segundo. **Não chame serviço externo depois de pegar um número `PED`**: a loja inteira ficaria esperando. A aprovação de doação com boleto faz isso, mas só segura outras doações.
- **Cinco dígitos** porque os números sorteados antes tinham quatro: a versão antiga e a nova podem rodar juntas sem coincidir.
- O número mostra ao cliente quantos pedidos a loja teve no dia. Ele não dá acesso a nada: as consultas usam o id.

### 5.5. Backup e cópia offsite (modelo "pull")
```mermaid
flowchart LR
  subgraph VPS[VPS Hostinger - k3s]
    CRON[cron 03:10] --> BK[backup-cluster.sh<br/>pg_dump + MinIO tar + Secret + SHA256 + .complete]
    BK --> DIR[(/var/backups/ecommerce)]
    SRV[backup-serve.sh<br/>comando forçado, somente leitura]
    DIR --> SRV
  end
  subgraph CASA[Rede de casa - home-server 1 TB]
    T[systemd timer 04:00] --> P[offsite-pull.sh]
    P -->|ssh restrict,command| SRV
    P --> HD[(/mnt/hd/Backups/ecommerce-livraria<br/>retenção 30 dias)]
  end
```
O VPS não alcança a rede de casa (NAT), então o servidor de casa **puxa**. A chave SSH só executa `latest`/`get` (sem shell, sem escrita). Cada cópia é validada
(SHA256 + `PGDMP`) e repetida se corrompida; só entra no destino com o marcador `.verified`.
Quando dá certo, o servidor de casa responde com `ack` (e o teste de restauração, com `drill`): o VPS grava só a hora em `/var/lib/ecommerce-metrics`, que o `node-exporter`
publica e os alertas `CopiaExternaAtrasada` e `TesteDeRestoreAtrasado` vigiam. `backup-serve.sh` continua sem escrita nos backups.

`kubectl exec -i ... 'cat > arquivo'` pode cortar a entrada e ainda sair com sucesso (reproduzido em 28/12). Por isso backup e restauração transferem o dump inteiro,
conferem o SHA256 nos dois lados e só então seguem; a restauração não apaga nada antes disso.

### 5.6. Monitoramento e alertas
Prometheus coleta: backend (`/actuator/prometheus`), blackbox (11 módulos), `node-exporter` (servidor), `kube-state-metrics` (Kubernetes), `postgres-exporter`, `redis-exporter`, RabbitMQ (`:15692`) e MinIO. As regras (`prometheus-rules`)
alimentam o **Alertmanager**, cujo destino (Telegram) está no Secret `alertmanager-config` (fora do git; criado por `alerts-setup.sh`). O alerta `Watchdog` (sempre ativo) valida o caminho;
o **vigia externo** (`deploy/vigia/`, timer do systemd num servidor de casa) testa a API e a loja pela internet a cada minuto e avisa no Telegram sem depender do VPS (ADMIN.md §12.4).

O `postgres-exporter` entra com o papel `metrics` (só `pg_monitor`), criado por um initContainer com senha aleatória. As métricas do MinIO não pedem senha, mas só são alcançáveis
de dentro do cluster: o Ingress público expõe apenas os dois buckets.

### 5.6.1. Testes de carga (28/12/2026)
- Roteiros k6 em `load-tests/`, fora do CI. Repita depois de mudar consulta de tela pública, pool de conexões ou limites do pod, e atualize a tabela de resultados.
- As threads virtuais aceitam muitas requisições ao mesmo tempo, mas cada uma ainda espera uma das 15 conexões de banco da instância. Por isso, reduzir consultas por requisição rende mais do que aumentar threads.
- **Limite de conexões:** `SERVER_TOMCAT_MAX_CONNECTIONS=1000` por instância (`backend.yaml`). O excesso espera na fila do sistema e pode expirar, mas o processo não fica sem memória.
- **Sondas em porta própria:** `ProbeConnectorConfig` abre a porta de `APP_PROBE_PORT` (8081 em produção; sem a variável, nada muda). Ela atende a mesma aplicação, com conexões separadas, e fica fora do Service e do Ingress. Sem isso, com o limite atingido, a sonda também espera e o Kubernetes reinicia um pod que só está cheio.
- O catálogo público não usa cache: com as consultas em bloco, a resposta é rápida e sempre atual (§5.4.13).

### 5.7. Decisões registradas
| Decisão | Motivo |
|---|---|
| Java só em versão **LTS** (hoje 25); 26 e 27 descartados | recebem correções por poucos meses. O 25 também deixa de prender a thread do sistema quando uma thread virtual espera dentro de `synchronized` |
| `--enable-native-access=ALL-UNNAMED` nas opções da JVM | o Netty (usado pelo cliente do Redis) carrega biblioteca nativa, e o Java avisa que vai bloquear isso em versão futura se não for autorizado |
| Swagger/OpenAPI **público** | decisão do dono; mitigado exigindo autenticação em quase todos os endpoints e limitando tentativas de login |
| Admin de desenvolvimento **temporário (45 dias)**, senha documentada | necessário para a configuração inicial; expira sozinho; login limitado a 5 falhas/15 min |
| Senha do `root` do VPS **não** rotacionada | não é exposta e o CSV de credenciais só é acessível com ela |
| Backup offsite no **servidor de casa** (pull) | independência do VPS e do Mac; custo zero |
| Vigia externo no `nuctuc-server`, em shell + systemd, sem serviço de terceiros | custo zero e sem dependência do VPS; o `home-server` passa semanas desligado e tem RAM defeituosa. Aviso só após 3 falhas seguidas, para não alarmar por oscilação |
| Painel de Operações só reinicia o **backend** | é o único módulo com mais de uma instância; os outros sairiam do ar. Uma `ValidatingAdmissionPolicy` impede que a conta do painel mude qualquer outra coisa |
| Livro em capítulos é **um só livro com vários arquivos** | não se vende capítulo separado; a compra libera todos os arquivos da variação |
| Nota de evento sai pela **matriz** | o evento não tem CNPJ; a numeração também é a da matriz, porque pertence ao CNPJ |
| Alertas: Telegram agora, app próprio depois | rapidez; viabilidade e opções em `DESIGN-SSO-E-ALERTAS.md` |
| Pagamento simulado **ligado por padrão** para loja sem chave | a loja de hoje é de testes; `APP_PAYMENTS_SIMULATED=false` desliga antes de vender de verdade |
| Trava de inadimplência vale também para boleto a prazo **ainda não vencido** | regra pedida: novo pedido só depois da quitação; o financeiro libera caso a caso, com motivo |
| Promoção em dias inteiros, horário de Brasília; no evento vale o preço do evento | simples de explicar no balcão; regra única em `Promotion.java` |
| Na planilha, "1.234" é mil duzentos e trinta e quatro; valor ilegível recusa a linha | padrão brasileiro; nunca gravar 0,00 em silêncio |
| Teste de restauração no `home-server`, trimestral, com contêineres descartáveis | prova a cópia externa de ponta a ponta sem tocar na produção |
| SSO | estudo pronto; aguarda escolha do IdP (Keycloak/Zitadel/Authentik) |

