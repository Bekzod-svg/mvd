package org.eclipse.edc;

import org.eclipse.edc.connector.controlplane.catalog.spi.policy.CatalogPolicyContext;
import org.eclipse.edc.connector.controlplane.contract.spi.policy.ContractNegotiationPolicyContext;
import org.eclipse.edc.connector.controlplane.contract.spi.policy.TransferProcessPolicyContext;
import org.eclipse.edc.policy.engine.spi.PolicyEngine;
import org.eclipse.edc.policy.engine.spi.RuleBindingRegistry;
import org.eclipse.edc.policy.model.Duty;
import org.eclipse.edc.policy.model.Operator;
import org.eclipse.edc.policy.model.Permission;
import org.eclipse.edc.policy.model.Prohibition;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;

import java.util.Map;
import java.util.Objects;

import static org.eclipse.edc.connector.controlplane.catalog.spi.policy.CatalogPolicyContext.CATALOG_SCOPE;
import static org.eclipse.edc.connector.controlplane.contract.spi.policy.ContractNegotiationPolicyContext.NEGOTIATION_SCOPE;
import static org.eclipse.edc.connector.controlplane.contract.spi.policy.TransferProcessPolicyContext.TRANSFER_SCOPE;
import static org.eclipse.edc.policy.engine.spi.PolicyEngine.ALL_SCOPES;
import static org.eclipse.edc.jsonld.spi.PropertyAndTypeNames.ODRL_USE_ACTION_ATTRIBUTE;


public class PolicyExtension implements ServiceExtension {

    // Existing claim-based constraint keys (mock-IAM)
    private static final String REGION_OPERAND = "region";
    private static final String CLIENT_ID_OPERAND = "client_id";

    // ODRL namespace (http://www.w3.org/ns/odrl/2/)
    private static final String ODRL_SCHEMA = "http://www.w3.org/ns/odrl/2/";

    /**
     * Prohibition: odrl:distribute
     * Used as BOTH the action URI and the constraint leftOperand in the policy JSON.
     * Registered function returns {@code false} → prohibition constraint not met
     * → prohibition is inactive → negotiation is never blocked.
     * Enforcement is contractual/declarative only (mock-IAM mode).
     */
    private static final String DISTRIBUTE_KEY = ODRL_SCHEMA + "distribute";

    /**
     * Duty: odrl:delete with constraint leftOperand odrl:timeElapsed.
     * Used as the constraint key; the function returns {@code true} (obligation acknowledged).
     * No post-transfer enforcement — the obligation is expressed in the signed contract.
     */
    private static final String DELETE_KEY        = ODRL_SCHEMA + "delete";
    private static final String TIME_ELAPSED_KEY  = ODRL_SCHEMA + "timeElapsed";

    @Inject
    private RuleBindingRegistry ruleBindingRegistry;

    @Inject
    private PolicyEngine policyEngine;

    @Override
    public String name() {
        return "Cadastral Data Policy Extension";
    }

    @Override
    public void initialize(ServiceExtensionContext context) {
        Monitor monitor = context.getMonitor();
        monitor.info("Initializing Cadastral Policy Extension...");

        ruleBindingRegistry.bind(ODRL_USE_ACTION_ATTRIBUTE, ALL_SCOPES);
        // Bind REGION
        ruleBindingRegistry.bind(REGION_OPERAND, CATALOG_SCOPE);
        ruleBindingRegistry.bind(REGION_OPERAND, NEGOTIATION_SCOPE);

        // Bind SECTOR
        ruleBindingRegistry.bind(CLIENT_ID_OPERAND, CATALOG_SCOPE);
        ruleBindingRegistry.bind(CLIENT_ID_OPERAND, NEGOTIATION_SCOPE);

        // Register REGION evaluation
        policyEngine.registerFunction(CatalogPolicyContext.class, Permission.class, REGION_OPERAND,
            (operator, rightValue, rule, ctx) -> evaluateClaim(monitor, operator, rightValue, ctx.participantAgent().getClaims(), "region"));
        
        policyEngine.registerFunction(ContractNegotiationPolicyContext.class, Permission.class, REGION_OPERAND,
            (operator, rightValue, rule, ctx) -> evaluateClaim(monitor, operator, rightValue, ctx.participantAgent().getClaims(), "region"));

        // Register SECTOR evaluation
        policyEngine.registerFunction(CatalogPolicyContext.class, Permission.class, CLIENT_ID_OPERAND,
            (operator, rightValue, rule, ctx) -> evaluateClaim(monitor, operator, rightValue, ctx.participantAgent().getClaims(), "client_id"));
        
        policyEngine.registerFunction(ContractNegotiationPolicyContext.class, Permission.class, CLIENT_ID_OPERAND,
            (operator, rightValue, rule, ctx) -> evaluateClaim(monitor, operator, rightValue, ctx.participantAgent().getClaims(), "client_id"));

        monitor.info("✓ Region and Sector constraints successfully registered.");

        // Prohibition: odrl:distribute
        // Scope: NEGOTIATION only — the consumer acknowledges the no-redistribution
        // clause when signing the contract. The function always returns false so
        // that the prohibition never technically blocks negotiation; enforcement is
        // purely contractual.
        ruleBindingRegistry.bind(DISTRIBUTE_KEY, NEGOTIATION_SCOPE);

        policyEngine.registerFunction(
                ContractNegotiationPolicyContext.class,
                Prohibition.class,
                DISTRIBUTE_KEY,
                (operator, rightValue, rule, ctx) -> {
                    monitor.info("\n====== PROHIBITION EVALUATION ======");
                    monitor.info("Rule     : odrl:distribute (no third-party redistribution)");
                    monitor.info("Decision : ACKNOWLEDGED — contractual obligation, not technically enforced (mock-IAM mode).");
                    monitor.info("===================================\n");
                    // Returning false → constraint condition NOT met → prohibition is INACTIVE.
                    // The clause is recorded in the signed contract but does not block access.
                    return false;
                });

        monitor.info("✓ 'distribute' prohibition registered (NEGOTIATION_SCOPE — contractual enforcement).");

        // Duty: odrl:delete with constraint odrl:timeElapsed
        // Scope: NEGOTIATION + TRANSFER — acknowledged at contract signing and again
        // at the moment of data handover. The function always returns true (obligation
        // noted); no post-transfer deletion is enforced in mock-IAM mode.
        ruleBindingRegistry.bind(DELETE_KEY,       NEGOTIATION_SCOPE);
        ruleBindingRegistry.bind(DELETE_KEY,       TRANSFER_SCOPE);
        ruleBindingRegistry.bind(TIME_ELAPSED_KEY, NEGOTIATION_SCOPE);
        ruleBindingRegistry.bind(TIME_ELAPSED_KEY, TRANSFER_SCOPE);

        policyEngine.registerFunction(
                ContractNegotiationPolicyContext.class,
                Duty.class,
                TIME_ELAPSED_KEY,
                (operator, rightValue, rule, ctx) -> {
                    monitor.info("\n====== DUTY EVALUATION [NEGOTIATION] ======");
                    monitor.info("Rule       : odrl:delete (data retention limit)");
                    monitor.info("Constraint : odrl:timeElapsed " + operator + " " + rightValue);
                    monitor.info("Decision   : ACKNOWLEDGED — consumer must delete data within "
                            + rightValue + ". Contractual obligation; not technically enforced (mock-IAM mode).");
                    monitor.info("==========================================\n");
                    return true; // Obligation acknowledged → duty evaluation passes.
                });

        policyEngine.registerFunction(
                TransferProcessPolicyContext.class,
                Duty.class,
                TIME_ELAPSED_KEY,
                (operator, rightValue, rule, ctx) -> {
                    monitor.info("\n====== DUTY EVALUATION [TRANSFER] ======");
                    monitor.info("Rule       : odrl:delete (data retention limit)");
                    monitor.info("Constraint : odrl:timeElapsed " + operator + " " + rightValue);
                    monitor.info("Decision   : RE-CONFIRMED at data handover — consumer must delete data within "
                            + rightValue + ". Contractual obligation; not technically enforced (mock-IAM mode).");
                    monitor.info("========================================\n");
                    return true; // Obligation re-confirmed → duty evaluation passes.
                });

        monitor.info("✓ 'delete/timeElapsed' duty registered (NEGOTIATION_SCOPE + TRANSFER_SCOPE — declarative enforcement).");
    }

    // Helper method to evaluate the claims map directly without generic context bounds
    private boolean evaluateClaim(Monitor monitor, Operator operator, Object rightValue, Map<String, Object> claims, String claimKey) {
        monitor.info("\n====== POLICY EVALUATION DEBUG ======");
        monitor.info("Evaluating Constraint : " + claimKey);
        monitor.info("Required Value (Right): " + rightValue);
        monitor.info("Operator Used         : " + operator);
        monitor.info("Incoming Token Claims : " + claims.toString());

        var claimValue = claims.get(claimKey);
        monitor.info("Extracted Token Value : " + claimValue);

        if (claimValue == null) {
            monitor.warning("RESULT: FAILED - '" + claimKey + "' claim is completely missing from the requester's token.");
            monitor.info("=====================================\n");
            return false;
        }

        if (operator == Operator.EQ) {
            boolean isMatch = Objects.equals(rightValue.toString(), claimValue.toString());
            if (isMatch) {
                monitor.info("RESULT: PASSED - Values match.");
            } else {
                monitor.warning("RESULT: FAILED - Token value '" + claimValue + "' does not match required '" + rightValue + "'.");
            }
            monitor.info("=====================================\n");
            return isMatch;
        }
        
        monitor.warning("RESULT: FAILED - Unsupported operator: " + operator);
        monitor.info("=====================================\n");
        return false;
    }
}