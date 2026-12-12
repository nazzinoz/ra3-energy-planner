// Chuyển một mô hình CP-SAT sang định dạng LP (CPLEX LP) để thử các solver MIP khác, ví dụ HiGHS. Chỉ nhận các loại ràng
// buộc mà fixedAmpsBound dùng: linear không có enforcement, bool_or (có thể có enforcement), at_most_one, exactly_one.
// Literal phủ định (chỉ số âm, -i - 1) viết thành 1 - x_i. Objective giữ nguyên hệ số của proto, luôn là Minimize; với
// mô hình maximize thì CP-SAT đã lưu hệ số đổi dấu, nên giá trị tối ưu của file LP là số đối của objective thật.
package ra3.experiments

import com.google.ortools.sat.ConstraintProto
import com.google.ortools.sat.CpModelProto

fun cpModelToLp(proto: CpModelProto): String {
    val out = StringBuilder()
    fun name(v: Int) = "x$v"
    // Tổng các literal: mỗi literal âm góp -x_i vào phần biến và 1 vào hằng số.
    fun literalSum(literals: List<Int>): Pair<List<Pair<Long, Int>>, Long> {
        var constant = 0L
        val terms = literals.map { l -> if (l >= 0) 1L to l else { constant += 1; -1L to (-l - 1) } }
        return terms to constant
    }
    fun termsText(terms: List<Pair<Long, Int>>): String {
        if (terms.isEmpty()) return "0 ${name(0)}"
        return terms.joinToString(" ") { (c, v) -> "${if (c >= 0) "+" else "-"} ${Math.abs(c)} ${name(v)}" }
    }

    out.append("Minimize\n obj: ")
    val objective = proto.objective
    out.append(termsText(objective.varsList.zip(objective.coeffsList).map { (v, c) -> c to v })).append("\nSubject To\n")
    var count = 0
    fun row(terms: List<Pair<Long, Int>>, sense: String, rhs: Long) {
        out.append(" c${count++}: ").append(termsText(terms)).append(" $sense $rhs\n")
    }
    for (c in proto.constraintsList) {
        when (c.constraintCase) {
            ConstraintProto.ConstraintCase.LINEAR -> {
                require(c.enforcementLiteralCount == 0) { "linear có enforcement chưa hỗ trợ" }
                val terms = c.linear.varsList.zip(c.linear.coeffsList).map { (v, k) ->
                    require(v >= 0) { "linear có literal phủ định chưa hỗ trợ" }
                    k to v
                }
                val domain = c.linear.domainList
                require(domain.size == 2) { "domain nhiều khoảng chưa hỗ trợ" }
                val (lo, hi) = domain[0] to domain[1]
                when {
                    lo == hi -> row(terms, "=", lo)
                    else -> {
                        if (lo > Long.MIN_VALUE / 2) row(terms, ">=", lo)
                        if (hi < Long.MAX_VALUE / 2) row(terms, "<=", hi)
                    }
                }
            }
            ConstraintProto.ConstraintCase.BOOL_OR -> {
                // Có literal trong bool_or đúng, hoặc có enforcement sai: tổng literal + tổng (1 - e) >= 1.
                val (terms, constant) = literalSum(c.boolOr.literalsList + c.enforcementLiteralList.map { -it - 1 })
                row(terms, ">=", 1 - constant)
            }
            ConstraintProto.ConstraintCase.AT_MOST_ONE -> {
                require(c.enforcementLiteralCount == 0)
                val (terms, constant) = literalSum(c.atMostOne.literalsList)
                row(terms, "<=", 1 - constant)
            }
            ConstraintProto.ConstraintCase.EXACTLY_ONE -> {
                require(c.enforcementLiteralCount == 0)
                val (terms, constant) = literalSum(c.exactlyOne.literalsList)
                row(terms, "=", 1 - constant)
            }
            else -> error("loại ràng buộc ${c.constraintCase} chưa hỗ trợ")
        }
    }
    val binaries = ArrayList<Int>()
    val generals = ArrayList<Int>()
    out.append("Bounds\n")
    proto.variablesList.forEachIndexed { i, v ->
        val (lo, hi) = v.getDomain(0) to v.getDomain(v.domainCount - 1)
        if (lo == 0L && hi == 1L) binaries.add(i) else { generals.add(i); out.append(" $lo <= ${name(i)} <= $hi\n") }
    }
    if (generals.isNotEmpty()) out.append("General\n").append(generals.joinToString("\n") { " ${name(it)}" }).append("\n")
    if (binaries.isNotEmpty()) out.append("Binary\n").append(binaries.joinToString("\n") { " ${name(it)}" }).append("\n")
    out.append("End\n")
    return out.toString()
}
