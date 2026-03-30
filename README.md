# Cadastral Geodata Space: Provider Node Deployment

This repository contains the deployment configuration for an Eclipse Dataspace Components (EDC) Provider node. It is designed to securely share cadastral geodata that has been anonymized using the **donut + cons geo indist** method.

The architecture utilizes a PostGIS database for spatial storage, PostgREST for automatic REST API generation, and a custom EDC Data Plane Proxy to enforce access control without exposing the internal database to the public internet.

## Architecture & Data Flow

This dataspace enforces a strict **Consumer Pull** architecture (`HttpData-PULL`). The provider does not push data to the consumer; instead, the provider issues a secure, time-bound Endpoint Data Reference (EDR) token that the consumer uses to query the data plane proxy.

### Transfer Flow Diagram

```mermaid
sequenceDiagram
    autonumber
    participant C as Consumer Connector
    participant P as Provider Control Plane
    participant DP as Provider Data Plane (Proxy)
    participant DB as PostgREST (Internal API)

    Note over C, P: Phase 1: Negotiation & Transfer Setup
    C->>P: ContractRequest (DSP Protocol)
    P-->>C: ContractAgreement finalized
    C->>P: TransferRequest (type: HttpData-PULL)
    
    Note over P, DP: Phase 2: Token Generation
    P->>DP: Trigger Public Endpoint Generator
    DP-->>C: EndpointDataReference (EDR Token & Proxy URL)
    
    Note over C, DB: Phase 3: Data Retrieval
    C->>DP: GET request to Proxy URL + EDR Token header
    DP->>DP: Validate EDR Token signature
    DP->>DB: Forward request to internal PostgREST (http://postgrest:3000)
    DB-->>DP: Return anonymized GeoJSON payload
    DP-->>C: Stream spatial data to Consumer
```

## Docker Environment Variables Setup

The system is deployed via Docker Compose. The following environment variables are critical for ensuring the connectors and databases route properly on the internal Docker bridge network.

### 1. Database Layer (`postgres`)
Stores the anonymized cadastral geometries.
* `POSTGRES_USER`: The database user (e.g., `edc`).
* `POSTGRES_PASSWORD`: The database password.
* `POSTGRES_DB`: The target database name (e.g., `spatial_data`).

### 2. API Layer (`postgrest`)
Translates Postgres rows into RESTful JSON/GeoJSON. It must connect to the database over Docker's internal network.
* `PGRST_DB_URI`: Internal connection string. **Must use the Docker service name (`postgres`), not `localhost`.** * *Format:* `postgres://<POSTGRES_USER>:<POSTGRES_PASSWORD>@postgres:5432/<POSTGRES_DB>`
* `PGRST_DB_SCHEMA`: The exposed database schema (e.g., `public`).
* `PGRST_DB_ANON_ROLE`: The role used for incoming web requests (e.g., `edc`).

### 3. EDC Provider Connector (`provider-connector`)
Handles Dataspace Protocol (DSP) negotiations and data proxying.
* `EDC_PARTICIPANT_ID`: Unique identifier for the provider organization.
* `EDC_DSP_CALLBACK_ADDRESS`: The internal URL where the connector receives DSP messages.
  * *Example:* `http://provider-connector:19194/protocol`
* `EDC_DATAPLANE_PROXY_PUBLIC_ENDPOINT`: The public-facing URL of the custom Proxy Controller. This exact URL is embedded into the EDR token.
  * *Example:* `http://<PROVIDER_PUBLIC_IP_OR_DOMAIN>:19291/public`

---

## Consumer Integration Guide

To consume the cadastral geodata, your EDC Consumer connector must be configured to interact with this Provider node using the Dataspace Protocol (DSP).

### 1. Prerequisites
Ensure you have the following connection details from our Provider node:
* **Provider Protocol URL:** The public endpoint of our Control Plane (e.g., `http://<PROVIDER_DOMAIN>:19194/protocol`).
* **Asset ID:** The specific identifier for the cadastral dataset being requested.

### 2. Transfer Configuration
When initiating the `TransferRequestDto`, you must specify the proxy transfer type:
```json
"transferType": "HttpData-PULL"
```
*Note: Provider Push transfers are not supported for this spatial dataset.*

### 3. Execution Steps
1. **Negotiate:** Send a `ContractRequest` to the Provider Protocol URL targeting the provided Asset ID.
2. **Transfer:** Once the agreement is `FINALIZED`, send the `TransferRequestDto`.
3. **Retrieve Token:** Query your local Consumer `/edrs` management endpoint to extract the EDR. You need the `endpoint` (the Provider's proxy URL) and the `authorization` (your secure Bearer token).
4. **Fetch:** Execute a standard HTTP `GET` request against the proxy `endpoint`, passing the `authorization` string in the request header:
   ```bash
   curl -X GET "<PROXY_ENDPOINT_URL>" \
        -H "Authorization: <YOUR_EDR_TOKEN>"
   ```
The proxy will validate the token and stream the anonymized geometries directly from the internal PostgREST API.