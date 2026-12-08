import {describe,expect,it} from "vitest";
import {filterNotices,validVerification,type Notice} from "./payment-notices";
const base:Notice = {id:"1",order_id:"order1",order_no:"SO-123",customer_id:"customer1",customer_name:"Tema Depot",customer_code:"C001",amount:"100.00",method:"BANK_TRANSFER",reference:"PAY-987",paid_on:"2026-12-01",status:"NEW",raised_name:"Buyer",has_slip:false,created_at:"2026-12-01T10:00:00Z",receipt_id:null,receipt_no:null,verified_amount:null,checked_name:null,check_note:null};
describe("cashier payment queue",() => {
 it("finds references, receipts, distributors and orders without changing the source",() => {
  const rows=[base,{...base,id:"2",receipt_no:"RC-456"}];
  for(const search of ["pay-987","SO-123","tema","c001"," RC-456 "]) expect(filterNotices(rows,{search,method:"ALL",evidenceOnly:false,sort:"oldest"}).length).toBeGreaterThan(0);
  expect(rows[0]).toBe(base);
 });
 it("combines method and evidence filters and sorts amounts numerically",() => {
  const rows=[base,{...base,id:"2",method:"MOMO",amount:"900",has_slip:true},{...base,id:"3",method:"MOMO",amount:"1000",has_slip:true}];
  expect(filterNotices(rows,{search:"",method:"MOMO",evidenceOnly:true,sort:"amount"}).map(n=>n.id)).toEqual(["3","2"]);
  expect(filterNotices(rows,{search:"missing",method:"ALL",evidenceOnly:false,sort:"newest"})).toEqual([]);
 });
 it("puts oldest reported payments first",() => {
  const later={...base,id:"2",created_at:"2026-12-02T10:00:00Z"};
  expect(filterNotices([later,base],{search:"",method:"ALL",evidenceOnly:false,sort:"oldest"}).map(n=>n.id)).toEqual(["1","2"]);
 });
});
describe("cashier verification safeguards",() => {
 const v={found:true,amount:"100.00",reported:"100",method:"BANK_TRANSFER",note:"",checked:true,mobile:false};
 it("requires statement matching, a positive amount and the actual provider",() => {
  expect(validVerification(v)).toBe(true);
  for(const amount of ["0","-1","1.234","NaN","Infinity",""]) expect(validVerification({...v,amount})).toBe(false);
  expect(validVerification({...v,checked:false})).toBe(false);
  expect(validVerification({...v,mobile:true})).toBe(false);
  expect(validVerification({...v,mobile:true,method:"TELECEL_CASH"})).toBe(true);
 });
 it("requires an explanation for mismatches and missing payments",() => {
  expect(validVerification({...v,amount:"90"})).toBe(false);
  expect(validVerification({...v,amount:"90",note:"Bank deducted fee"})).toBe(true);
  expect(validVerification({...v,found:false})).toBe(false);
  expect(validVerification({...v,found:false,note:"Recheck the reference",checked:false})).toBe(true);
 });
});
