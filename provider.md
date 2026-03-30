# Cadastral Data Space: Provider Node Deployment

This repository deploys the Eclipse Dataspace Components (EDC) Provider connector, a PostGIS spatial database, and a PostgREST API. This infrastructure securely hosts cadastral geometries anonymized via the **donut + cons geo indist** method.

This deployment utilizes a pre-built Docker image from a container registry. No local compilation is required.

## Architecture: Consumer Pull

This dataspace enforces a strict **Consumer Pull** architecture (`HttpData-PULL`). 

```mermaid
sequenceDiagram
    autonumber
    participant C as Consumer Connector
    participant P as Provider Control Plane
    participant DP as Provider Data Plane (Proxy)
    participant DB as PostgREST (Internal API)

    Note over C, P: Phase 1: Negotiation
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

## 1. Directory Setup
Ensure your Azure VM has the following three files in the same directory:
1. `docker-compose.yml`
2. `init.sql`
3. `provider-setup.sh`

## 2. Database Initialization (`init.sql`)
This script bootstraps the spatial database and sets up the required permissions for the REST API.

```sql
CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE public.anonymized_parcels (
    id SERIAL PRIMARY KEY,
    parcel_id VARCHAR(255) NOT NULL,
    geom GEOMETRY(Polygon, 4326),
    anonymization_method VARCHAR(50) DEFAULT 'donut + cons geo indist'
);

-- Insert sample geometry for connection testing
INSERT INTO public.anonymized_parcels (parcel_id, geom) 
VALUES ('TEST-001', ST_GeomFromText('POLYGON((0 0, 1 0, 1 1, 0 1, 0 0))', 4326));

GRANT USAGE ON SCHEMA public TO edc;
GRANT SELECT ON public.anonymized_parcels TO edc;
```

## 3. Docker Deployment (`docker-compose.yml`)
**CRITICAL:** Replace `<YOUR_AZURE_PUBLIC_IP>` in the `EDC_DSP_CALLBACK_ADDRESS` and `EDC_DATAPLANE_PROXY_PUBLIC_ENDPOINT` variables with your server's actual public IP address.

```yaml
version: '3.8'

services:
  postgres:
    image: postgis/postgis:15-3.4
    environment:
      - POSTGRES_USER=edc
      - POSTGRES_PASSWORD=edcpassword
      - POSTGRES_DB=spatial_data
    ports:
      - "5432:5432"
    volumes:
      - ./init.sql:/docker-entrypoint-initdb.d/init.sql

  postgrest:
    image: postgrest/postgrest:latest
    environment:
      - PGRST_DB_URI=postgres://edc:edcpassword@postgres:5432/spatial_data
      - PGRST_DB_SCHEMA=public
      - PGRST_DB_ANON_ROLE=edc
    ports:
      - "3001:3000"
    depends_on:
      - postgres

  provider-connector:
    image: your-username/edc-provider-connector:latest
    environment:
      - EDC_PARTICIPANT_ID=provider
      - EDC_API_AUTH_KEY=password
      - WEB_HTTP_PORT=19191
      - WEB_HTTP_PATH=/api
      - WEB_HTTP_CONTROL_PORT=19192
      - WEB_HTTP_CONTROL_PATH=/control
      - WEB_HTTP_MANAGEMENT_PORT=19193
      - WEB_HTTP_MANAGEMENT_PATH=/management
      - WEB_HTTP_PROTOCOL_PORT=19194
      - WEB_HTTP_PROTOCOL_PATH=/protocol
      - WEB_HTTP_VERSION_PORT=19195
      - WEB_HTTP_VERSION_PATH=/version
      - WEB_HTTP_PUBLIC_PORT=19291
      - WEB_HTTP_PUBLIC_PATH=/public
      
      # Network Routing (Replace with Public IP)
      - EDC_DSP_CALLBACK_ADDRESS=http://<YOUR_AZURE_PUBLIC_IP>:19194/protocol
      - EDC_DATAPLANE_PROXY_PUBLIC_ENDPOINT=http://<YOUR_AZURE_PUBLIC_IP>:19291/public
      
      - EDC_TRANSFER_PROXY_TOKEN_SIGNER_PRIVATEKEY_ALIAS=private-key
      - EDC_TRANSFER_PROXY_TOKEN_VERIFIER_PUBLICKEY_ALIAS=public-key
    ports:
      - "19193:19193"
      - "19194:19194"
      - "19291:19291"
    depends_on:
      - postgres
```

## 4. Asset Registration (`provider-setup.sh`)
Once the containers are running, execute this script to register the database endpoint into the EDC control plane.

```bash
#!/bin/bash
PROVIDER_API="http://localhost:19193/management/v3"
API_KEY="password"

echo "Creating Asset..."
curl -s -X POST "$PROVIDER_API/assets" -H "X-Api-Key: $API_KEY" -H "Content-Type: application/json" -d '{
    "@context": { "@vocab": "[https://w3id.org/edc/v0.0.1/ns/](https://w3id.org/edc/v0.0.1/ns/)" },
    "@id": "cadastral-asset-01",
    "properties": { "name": "Anonymized Cadastral Parcels" },
    "dataAddress": { "type": "HttpData", "baseUrl": "http://postgrest:3000/anonymized_parcels" }
}' > /dev/null

echo "Creating Policy..."
curl -s -X POST "$PROVIDER_API/policydefinitions" -H "X-Api-Key: $API_KEY" -H "Content-Type: application/json" -d '{
    "@context": { "@vocab": "[https://w3id.org/edc/v0.0.1/ns/](https://w3id.org/edc/v0.0.1/ns/)", "odrl": "[http://www.w3.org/ns/odrl/2/](http://www.w3.org/ns/odrl/2/)" },
    "@id": "no-constraint-policy",
    "policy": { "@context": "[http://www.w3.org/ns/odrl.jsonld](http://www.w3.org/ns/odrl.jsonld)", "@type": "Set", "permission": [], "prohibition": [], "obligation": [] }
}' > /dev/null

echo "Creating Contract Definition..."
curl -s -X POST "$PROVIDER_API/contractdefinitions" -H "X-Api-Key: $API_KEY" -H "Content-Type: application/json" -d '{
    "@context": { "@vocab": "[https://w3id.org/edc/v0.0.1/ns/](https://w3id.org/edc/v0.0.1/ns/)" },
    "@id": "cadastral-contract-def",
    "accessPolicyId": "no-constraint-policy",
    "contractPolicyId": "no-constraint-policy",
    "assetsSelector": []
}' > /dev/null
echo "✅ Setup Complete. Ready for Consumer requests."
```

## Execution
```bash
sudo docker-compose up -d
chmod +x provider-setup.sh
./provider-setup.sh
```