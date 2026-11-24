package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.DemandMapper;
import com.wallace.whocool.vo.DemandModels;
import com.wallace.whocool.vo.PageView;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DemandService {
    private final ManyibaoAccountMapper accounts;
    private final ManyibaoPasswordCipher cipher;
    private final DemandGateway gateway;
    private final DemandMapper documents;
    private final TransactionTemplate transactions;

    public DemandService(ManyibaoAccountMapper accounts, ManyibaoPasswordCipher cipher, DemandGateway gateway,
            DemandMapper documents, TransactionTemplate transactions) {
        this.accounts=accounts;this.cipher=cipher;this.gateway=gateway;this.documents=documents;this.transactions=transactions;
    }
    public PageView<DemandModels.Delivery> query(long owner,long accountId,int page) {
        return query(owner,accountId,page,false,null,null);
    }
    public PageView<DemandModels.Delivery> query(long owner,long accountId,int page,boolean driver,LocalDate startDate,LocalDate endDate) {
        var account=accounts.find(owner,accountId);
        if (account==null) throw missing();
        String password=cipher.decrypt(owner,account.username(),account.passwordCiphertext());
        var result=driver?gateway.driverPage(account,password,page,startDate,endDate):gateway.demandPage(account,password,page);
        unchanged(account,accounts.find(owner,accountId));
        return transactions.execute(status -> {
            unchanged(account,accounts.lock(owner,accountId));
            for (var item:result.items()) {
                if (documents.upsert(owner,accountId,item)==null) throw mismatch();
                if(result.rawResponseJson()!=null)documents.saveRawList(owner,accountId,item.id(),result.rawResponseJson());
            }
            return result;
        });
    }
    /** PDF 只允许下载本账号已查询的司机货单，返回前再次确认账号凭据仍有效。 */
    public DriverPdf downloadDriverPdf(long owner, long accountId, String deliveryId) {
        var account = accounts.find(owner, accountId);
        if (account == null) throw missing();
        var document = documents.document(owner, accountId, deliveryId);
        if (document == null || !document.info().usesDriverDetails()) throw missing();
        String password = cipher.decrypt(owner, account.username(), account.passwordCiphertext());
        byte[] bytes = gateway.driverPdf(account, password, document.info());
        unchanged(account, accounts.find(owner, accountId));
        String orderNo = document.billNo().replaceAll("[^\\p{L}\\p{N}._-]", "_");
        return new DriverPdf("门店送货单_" + orderNo + ".pdf", bytes);
    }

    /** 已校验的原始 PDF 响应字节和供浏览器使用的文件名。 */
    public record DriverPdf(String filename, byte[] bytes) { }

    static void unchanged(ManyibaoAccount before,ManyibaoAccount current) {
        if (current==null) throw missing();
        if (!current.username().equals(before.username()) || !current.passwordCiphertext().equals(before.passwordCiphertext()))
            throw new ApiException(HttpStatus.CONFLICT,"MANYIBAO_ACCOUNT_CHANGED","满意堡账号信息已变更，请重新获取");
    }
    static ApiException missing() { return new ApiException(HttpStatus.NOT_FOUND,"MANYIBAO_ACCOUNT_NOT_FOUND","满意堡账号或货单不存在，请重新查询"); }
    static ApiException mismatch() { return new ApiException(HttpStatus.BAD_GATEWAY,"DEMAND_SCOPE_MISMATCH","货单明细与当前账号或单据不一致，请刷新后重试"); }
}
